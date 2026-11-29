package com.rescateanimal.backend.security;

import com.rescateanimal.backend.service.AuditoriaService;
import com.rescateanimal.backend.service.AuditoriaService.Evento;
import com.rescateanimal.backend.service.AuditoriaService.Resultado;
import com.rescateanimal.backend.service.AuthService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Cierra una sesión del panel que ya no debe seguir abierta, en la primera
 * petición en que deja de deberlo.
 *
 * POR QUÉ HACE FALTA. La sesión guarda quién entró y con qué rol, y no vuelve a
 * mirar la base de datos. Sin esto, una protectora rechazada o una cuenta
 * bloqueada con la sesión abierta seguiría operando hasta cerrarla. El token de
 * la API tiene el mismo problema y lo resuelve JwtAuthFilter cargando la cuenta
 * en cada petición; aquí se hace lo mismo, con las reglas del login
 * (AuthService.motivoParaCerrarSesionPanel).
 *
 * Y LA INACTIVIDAD. La sesión de Tomcat caduca tras 30 minutos sin peticiones,
 * pero la página del chat consulta los mensajes nuevos cada 5 segundos: con la
 * pestaña abierta, la sesión no caducaría nunca. Por eso se guarda aparte la
 * última petición que hizo LA PERSONA, sin contar las automáticas, que el JS
 * marca con la cabecera X-Peticion-Automatica. Marcarla solo acorta la sesión
 * de quien la pone, así que no hace falta fiarse de nada.
 *
 * Al cerrar: queda en la auditoría (EXPULSION_PANEL con el motivo), se invalida
 * la sesión y se manda al login con el motivo, o un 401 si era una petición de
 * la API JSON del panel.
 *
 * NO ES UN BEAN, por lo mismo que LimiteIntentosGestionFilter.
 */
@Slf4j
public class VigenciaSesionGestionFilter extends OncePerRequestFilter {

    /** Cuándo se entró: para compararlo con el último cambio de contraseña. */
    public static final String INICIO = "gestion.inicio";
    /** La última petición que no fue automática. */
    public static final String ULTIMA_ACTIVIDAD = "gestion.ultimaActividad";
    /** La cabecera con la que el JS del panel marca sus consultas periódicas. */
    public static final String CABECERA_AUTOMATICA = "X-Peticion-Automatica";

    private final AuthService authService;
    private final AuditoriaService auditoria;
    private final Clock reloj;
    private final Duration inactividadMaxima;
    private final String paginaLogin;
    private final String prefijoApi;

    public VigenciaSesionGestionFilter(AuthService authService, AuditoriaService auditoria, Clock reloj,
                                       Duration inactividadMaxima, String paginaLogin, String prefijoApi) {
        this.authService = authService;
        this.auditoria = auditoria;
        this.reloj = reloj;
        this.inactividadMaxima = inactividadMaxima;
        this.paginaLogin = paginaLogin;
        this.prefijoApi = prefijoApi;
    }

    /**
     * Los recursos estáticos (/gestion/recursos/**: CSS, JS, icono) no pasan:
     * se sirven sin sesión, no son actividad de la persona —los pide el
     * navegador al pintar cualquier página— y comprobarlos costaría una
     * consulta a la base de datos por archivo.
     */
    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        return request.getRequestURI().startsWith(RECURSOS);
    }

    /** Donde viven el CSS, el JS y el icono del panel. */
    static final String RECURSOS = "/gestion/recursos/";

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain)
            throws ServletException, IOException {

        Authentication autenticacion = SecurityContextHolder.getContext().getAuthentication();
        HttpSession sesion = request.getSession(false);
        if (sesion == null || autenticacion == null
                || !(autenticacion.getPrincipal() instanceof UsuarioPrincipal usuario)) {
            filterChain.doFilter(request, response);
            return;
        }

        Instant ahora = reloj.instant();
        Optional<Resultado> motivo = inactiva(sesion, ahora)
                ? Optional.of(Resultado.INACTIVIDAD)
                : authService.motivoParaCerrarSesionPanel(
                        usuario.getId(), usuario.getRol(), (Instant) sesion.getAttribute(INICIO));

        if (motivo.isPresent()) {
            log.info("Sesión del panel cerrada para el usuario {}: {}", usuario.getId(), motivo.get());
            auditoria.registrar(Evento.EXPULSION_PANEL, motivo.get(), usuario.getId());
            sesion.invalidate();
            SecurityContextHolder.clearContext();
            responder(request, response, motivo.get());
            return;
        }

        if (request.getHeader(CABECERA_AUTOMATICA) == null) {
            sesion.setAttribute(ULTIMA_ACTIVIDAD, ahora);
        }
        filterChain.doFilter(request, response);
    }

    private boolean inactiva(HttpSession sesion, Instant ahora) {
        Instant ultima = (Instant) sesion.getAttribute(ULTIMA_ACTIVIDAD);
        return ultima != null && ultima.plus(inactividadMaxima).isBefore(ahora);
    }

    private void responder(HttpServletRequest request, HttpServletResponse response, Resultado motivo)
            throws IOException {
        if (request.getRequestURI().startsWith(prefijoApi)) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            // Solo constantes: el motivo es un enum, no hay nada que escapar.
            response.getWriter().write("{\"codigo\":\"SESION_CERRADA\",\"motivo\":\"" + motivo.name() + "\"}");
            return;
        }
        response.sendRedirect(paginaLogin + "?error=" + motivo.name());
    }
}
