package com.rescateanimal.backend.security;

import com.rescateanimal.backend.service.AuditoriaService;
import com.rescateanimal.backend.service.AuditoriaService.Evento;
import com.rescateanimal.backend.service.AuditoriaService.Resultado;
import com.rescateanimal.backend.service.ControlIntentosService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.NonNull;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;

/**
 * Límite de intentos del login del panel web: el mismo que el de la API, y
 * además EL MISMO CONTADOR.
 *
 * Las claves son exactamente las de LimiteIntentosAutenticacionFilter: "ip:"
 * con la dirección de origen y "cuenta:/api/auth/login:" con el email. Así, los
 * intentos contra una cuenta suman igual vengan de la app o del panel, y abrir
 * una segunda puerta no duplica los cinco intentos que tiene quien prueba
 * contraseñas. Los topes y la ventana son las mismas propiedades
 * (app.auth.*). LimiteIntentosGestionTest fija que los contadores se comparten.
 *
 * Va en la cadena del panel antes de autenticar, como el de la API: un intento
 * de más no llega a costar ni una consulta ni un BCrypt. El de la API no sirve
 * tal cual porque lee el email de un cuerpo JSON y responde JSON; este lo lee
 * del formulario y devuelve a la página de login.
 *
 * NO ES UN BEAN: Spring Boot inscribe como filtro de servlet cualquier bean de
 * tipo Filter, y este solo tiene que correr dentro de la cadena del panel.
 */
@Slf4j
public class LimiteIntentosGestionFilter extends OncePerRequestFilter {

    /** Código del rechazo, el mismo que devuelve la API. */
    static final String CODIGO = "DEMASIADOS_INTENTOS";

    private final ControlIntentosService controlIntentos;
    private final AuditoriaService auditoria;
    private final String rutaLogin;
    private final String paginaLogin;
    private final int maximoPorCuenta;
    private final int maximoPorIp;
    private final Duration ventana;

    public LimiteIntentosGestionFilter(ControlIntentosService controlIntentos, AuditoriaService auditoria,
                                       String rutaLogin, int maximoPorCuenta, int maximoPorIp,
                                       Duration ventana) {
        this.controlIntentos = controlIntentos;
        this.auditoria = auditoria;
        this.rutaLogin = rutaLogin;
        this.paginaLogin = rutaLogin + "?error=" + CODIGO;
        this.maximoPorCuenta = maximoPorCuenta;
        this.maximoPorIp = maximoPorIp;
        this.ventana = ventana;
    }

    /** La clave por cuenta, compartida con el login de la API. */
    public static String clavePorCuenta(String email) {
        String normalizado = normalizar(email);
        return normalizado == null ? null
                : "cuenta:" + LimiteIntentosAutenticacionFilter.RUTA_LOGIN + ":" + normalizado;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        return !"POST".equalsIgnoreCase(request.getMethod()) || !rutaLogin.equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain)
            throws ServletException, IOException {

        if (controlIntentos.registrarYComprobar("ip:" + request.getRemoteAddr(), maximoPorIp, ventana)) {
            log.warn("Demasiados intentos de login en el panel desde una misma dirección");
            auditoria.registrar(Evento.LIMITE_INTENTOS, Resultado.BLOQUEADO_POR_IP, null);
            response.sendRedirect(paginaLogin);
            return;
        }

        String clave = clavePorCuenta(request.getParameter("email"));
        if (clave != null && controlIntentos.registrarYComprobar(clave, maximoPorCuenta, ventana)) {
            log.warn("Demasiados intentos de login en el panel contra una misma cuenta");
            auditoria.registrar(Evento.LIMITE_INTENTOS, Resultado.BLOQUEADO_POR_CUENTA, null);
            response.sendRedirect(paginaLogin);
            return;
        }

        filterChain.doFilter(request, response);
    }

    /** Como el login: sin espacios alrededor y en minúsculas. */
    private static String normalizar(String email) {
        if (email == null) {
            return null;
        }
        String normalizado = email.trim().toLowerCase();
        return normalizado.isEmpty() ? null : normalizado;
    }
}
