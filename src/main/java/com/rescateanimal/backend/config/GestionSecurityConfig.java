package com.rescateanimal.backend.config;

import com.rescateanimal.backend.model.enums.Rol;
import com.rescateanimal.backend.security.GestionAuthenticationProvider;
import com.rescateanimal.backend.security.LimiteIntentosGestionFilter;
import com.rescateanimal.backend.security.UsuarioPrincipal;
import com.rescateanimal.backend.security.VigenciaSesionGestionFilter;
import com.rescateanimal.backend.service.AuditoriaService;
import com.rescateanimal.backend.service.AuditoriaService.Evento;
import com.rescateanimal.backend.service.AuditoriaService.Resultado;
import com.rescateanimal.backend.service.AuthService;
import com.rescateanimal.backend.service.ControlIntentosService;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.RequestCacheConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.LogoutHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

import java.time.Clock;
import java.time.Duration;

/**
 * Seguridad del panel web de gestión (/gestion/**): sesión con cookie y
 * formulario de login, para protectoras ACTIVAS y administradores.
 *
 * ES UNA SEGUNDA CADENA, Y LA DE LA API NO SE TOCA. Las dos piden cosas
 * opuestas: la API es stateless, con el token en una cabecera que un sitio de
 * terceros no puede poner, y por eso no necesita CSRF; el panel lo usa un
 * navegador que manda la cookie solo, y por eso necesita CSRF, cabeceras de
 * página y caducidad por inactividad. Mezclarlo en una cadena obligaría a abrir
 * excepciones en la otra. Esta va primero (@Order(1)) y solo atiende
 * /gestion/**; la de SecurityConfig, sin orden, va detrás y atiende todo lo
 * demás igual que antes.
 *
 * NI UNA CREDENCIAL CRUZA DE UNA A OTRA. Esta cadena no lleva JwtAuthFilter, así
 * que un token no abre ninguna página del panel; la de la API es STATELESS y no
 * lee la sesión, y además la cookie tiene la ruta /gestion y el navegador no la
 * manda a /api. CadenasDeSeguridadTest lo comprueba en los dos sentidos.
 *
 * LO QUE COMPRUEBA CADA PETICIÓN, EN ORDEN:
 * 1. CSRF en todo lo que no sea GET (formularios y fetch), con el token en la sesión.
 * 2. El límite de intentos, en el POST del login (LimiteIntentosGestionFilter).
 * 3. Las credenciales, en ese mismo POST (GestionAuthenticationProvider).
 * 4. Que la sesión siga valiendo (VigenciaSesionGestionFilter).
 * 5. El rol de la ruta, y luego el @PreAuthorize del controller y la propiedad
 *    de cada recurso en su service, igual que en la API.
 */
@Configuration
public class GestionSecurityConfig {

    public static final String RAIZ = "/gestion";
    public static final String LOGIN = RAIZ + "/login";
    public static final String LOGOUT = RAIZ + "/logout";
    public static final String ACCESO_DENEGADO = RAIZ + "/acceso-denegado";
    /** Las rutas JSON del panel (la consulta del chat): sin sesión, 401 en vez del login. */
    public static final String API = RAIZ + "/api/";
    public static final String INICIO_PROTECTORA = RAIZ + "/protectora/animales";
    public static final String INICIO_ADMIN = RAIZ + "/admin/protectoras";

    /**
     * Solo recursos propios. 'self' cubre también las fotos, que son rutas
     * relativas /fotos/<nombre> del mismo origen. Sin 'unsafe-inline': ni un
     * script ni un estilo en línea en las plantillas.
     */
    static final String POLITICA_DE_CONTENIDO = "default-src 'self'; script-src 'self'; style-src 'self'; "
            + "img-src 'self'; connect-src 'self'; font-src 'self'; object-src 'none'; "
            + "form-action 'self'; frame-ancestors 'none'; base-uri 'none'";

    @Bean
    @Order(1)
    public SecurityFilterChain cadenaGestion(
            HttpSecurity http,
            AuthService authService,
            AuditoriaService auditoria,
            ControlIntentosService controlIntentos,
            Clock reloj,
            @Value("${server.servlet.session.timeout}") Duration inactividadMaxima,
            @Value("${server.servlet.session.cookie.name}") String cookie,
            @Value("${app.auth.max-intentos-cuenta}") int maximoPorCuenta,
            @Value("${app.auth.max-intentos-ip}") int maximoPorIp,
            @Value("${app.auth.ventana-intentos-minutos}") int ventanaMinutos) throws Exception {

        http
                .securityMatcher(GestionSecurityConfig::esDelPanel)
                // Solo este proveedor, y solo en esta cadena.
                .authenticationManager(new ProviderManager(new GestionAuthenticationProvider(authService)))

                .authorizeHttpRequests(rutas -> rutas
                        // El reenvío a la página de acceso denegado y a la de error.
                        .dispatcherTypeMatchers(DispatcherType.FORWARD, DispatcherType.ERROR).permitAll()
                        .requestMatchers(LOGIN, ACCESO_DENEGADO, RAIZ + "/recursos/**").permitAll()
                        .requestMatchers(RAIZ + "/protectora/**", API + "**").hasRole(Rol.PROTECTORA.name())
                        .requestMatchers(RAIZ + "/admin/**").hasRole(Rol.ADMIN.name())
                        .anyRequest().authenticated())

                .formLogin(login -> login
                        .loginPage(LOGIN)
                        .loginProcessingUrl(LOGIN)
                        .usernameParameter("email")
                        .passwordParameter("password")
                        .successHandler(alEntrar(controlIntentos, reloj))
                        .failureHandler(alFallar()))

                // Por POST y con CSRF: un enlace o una imagen de otra web no puede
                // cerrar la sesión de nadie.
                .logout(salida -> salida
                        .logoutUrl(LOGOUT)
                        .addLogoutHandler(alSalir(auditoria))
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies(cookie)
                        .logoutSuccessUrl(LOGIN + "?salida"))

                // Nuevo identificador de sesión al entrar: el de antes del login
                // (el que tenía la página del formulario) deja de valer.
                .sessionManagement(sesion -> sesion.sessionFixation(fijacion -> fijacion.changeSessionId()))
                // Tras el login se va siempre al inicio del rol, no a la última
                // página pedida: no hace falta guardarla.
                .requestCache(RequestCacheConfigurer::disable)

                // Sin sesión: 401 en la API JSON y el login en todo lo demás. Se
                // fija entero, sin dejarlo a formLogin, que solo manda al login
                // a quien pide text/html y al resto le daría el 401 de la API.
                .exceptionHandling(errores -> errores
                        .authenticationEntryPoint(DelegatingAuthenticationEntryPoint.builder()
                                .addEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                                        PathPatternRequestMatcher.withDefaults().matcher(API + "**"))
                                .defaultEntryPoint(new LoginUrlAuthenticationEntryPoint(LOGIN))
                                .build())
                        .accessDeniedHandler(accesoDenegado()))

                .headers(cabeceras -> cabeceras
                        .contentSecurityPolicy(csp -> csp.policyDirectives(POLITICA_DE_CONTENIDO))
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        .frameOptions(marcos -> marcos.deny()))
                // X-Content-Type-Options: nosniff y Cache-Control: no-store (con
                // no-cache, max-age=0 y must-revalidate) son de serie en toda la
                // cadena: también las páginas autenticadas.

                .addFilterBefore(new LimiteIntentosGestionFilter(controlIntentos, auditoria, LOGIN,
                                maximoPorCuenta, maximoPorIp, Duration.ofMinutes(ventanaMinutos)),
                        UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new VigenciaSesionGestionFilter(authService, auditoria, reloj,
                                inactividadMaxima, LOGIN, API),
                        AuthorizationFilter.class);

        return http.build();
    }

    /**
     * Qué peticiones atiende esta cadena: las de /gestion y /gestion/**, y
     * también el reenvío de ERROR de una de ellas.
     *
     * LO SEGUNDO NO ES UN DETALLE. Cuando Spring responde con sendError —una
     * ruta del panel que no existe, un GET a una acción POST, una subida por
     * encima del límite—, Tomcat reenvía a /error, que no empieza por /gestion.
     * Con un matcher de ruta lo atendía la cadena de la API, que no lee la
     * sesión y respondía 401 sin cuerpo a quien tenía la sesión abierta. Mirando
     * la ruta original del error, ese reenvío pasa por aquí, con la sesión y las
     * cabeceras del panel, y GestionErrorViewResolver pinta la página de error.
     */
    static boolean esDelPanel(HttpServletRequest request) {
        if (request.getDispatcherType() == DispatcherType.ERROR) {
            return request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) instanceof String original
                    && esRutaDelPanel(original);
        }
        return esRutaDelPanel(request.getRequestURI());
    }

    /** /gestion o algo debajo; no /gestionar ni nada que solo empiece igual. */
    public static boolean esRutaDelPanel(String ruta) {
        return ruta.equals(RAIZ) || ruta.startsWith(RAIZ + "/");
    }

    /** La página de inicio de cada rol con panel. */
    public static String inicioDe(Rol rol) {
        return rol == Rol.ADMIN ? INICIO_ADMIN : INICIO_PROTECTORA;
    }

    /**
     * Tras un login correcto: apunta cuándo empezó la sesión, pone a cero el
     * contador de intentos de la cuenta (como el login de la API) y va al inicio
     * del rol.
     */
    private static AuthenticationSuccessHandler alEntrar(ControlIntentosService controlIntentos, Clock reloj) {
        return (request, response, autenticacion) -> {
            UsuarioPrincipal usuario = (UsuarioPrincipal) autenticacion.getPrincipal();
            HttpSession sesion = request.getSession();
            sesion.setAttribute(VigenciaSesionGestionFilter.INICIO, reloj.instant());
            sesion.setAttribute(VigenciaSesionGestionFilter.ULTIMA_ACTIVIDAD, reloj.instant());
            String clave = LimiteIntentosGestionFilter.clavePorCuenta(request.getParameter("email"));
            if (clave != null) {
                controlIntentos.reiniciar(clave);
            }
            response.sendRedirect(inicioDe(usuario.getRol()));
        };
    }

    /**
     * Vuelve al login con el código del rechazo, que la página traduce con una
     * lista cerrada: nada de lo que se tecleó vuelve a la página.
     */
    private static AuthenticationFailureHandler alFallar() {
        return (request, response, error) -> {
            String codigo = error instanceof GestionAuthenticationProvider.AccesoRechazado rechazo
                    ? rechazo.getCodigo()
                    : "CREDENCIALES_INVALIDAS";
            response.sendRedirect(LOGIN + "?error=" + codigo);
        };
    }

    /** El logout queda en la auditoría con la cuenta que sale. */
    private static LogoutHandler alSalir(AuditoriaService auditoria) {
        return (request, response, autenticacion) -> {
            if (autenticacion != null && autenticacion.getPrincipal() instanceof UsuarioPrincipal usuario) {
                auditoria.registrar(Evento.LOGOUT_PANEL, Resultado.OK, usuario.getId());
            }
        };
    }

    /**
     * 403 con la página del panel: el rol no basta (una protectora en
     * /gestion/admin) o falta el token CSRF. En la API JSON del panel, 403 sin
     * página.
     */
    private static org.springframework.security.web.access.AccessDeniedHandler accesoDenegado() {
        AccessDeniedHandlerImpl pagina = new AccessDeniedHandlerImpl();
        pagina.setErrorPage(ACCESO_DENEGADO);
        return (request, response, error) -> {
            if (request.getRequestURI().startsWith(API)) {
                // Sin sendError: el reenvío a /error lo atendería la cadena de la
                // API, que no conoce esta sesión y lo convertiría en un 401.
                response.setStatus(HttpStatus.FORBIDDEN.value());
                response.setContentType("application/json");
                response.getWriter().write("{\"codigo\":\"ACCESO_DENEGADO\"}");
                return;
            }
            pagina.handle(request, response, error);
        };
    }
}
