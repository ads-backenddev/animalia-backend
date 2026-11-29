package com.rescateanimal.backend.controller.gestion;

import com.rescateanimal.backend.config.GestionSecurityConfig;
import com.rescateanimal.backend.security.UsuarioPrincipal;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.webmvc.autoconfigure.error.ErrorViewResolver;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.ModelAndView;

import java.util.HashMap;
import java.util.Map;

/**
 * La página de error del panel para los errores que no salen de un controller
 * del panel: una ruta de /gestion que no existe (404), un GET a una acción que
 * es POST (405), un archivo por encima del límite de subida (413) o un fallo al
 * pintar una plantilla. Esos no los ve GestionPaginasAdvice, porque no hay
 * método de controller que los lance: Spring responde con sendError y Tomcat
 * reenvía a /error, que pinta BasicErrorController con esta vista.
 *
 * Solo para lo que se pidió bajo /gestion y no es su API JSON (que se queda con
 * el JSON de siempre). Para todo lo demás devuelve null y Spring Boot sigue con
 * su página por defecto, como antes.
 *
 * Que ese reenvío llegue con la sesión y las cabeceras del panel, y no como un
 * 401 de la cadena de la API, lo hace GestionSecurityConfig.esDelPanel.
 */
@Component
public class GestionErrorViewResolver implements ErrorViewResolver {

    static final String TAMANYO_MAXIMO = "5 MB";

    @Override
    public ModelAndView resolveErrorView(HttpServletRequest request, HttpStatus estado, Map<String, Object> modelo) {
        Object uri = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        if (!(uri instanceof String ruta) || !GestionSecurityConfig.esRutaDelPanel(ruta)
                || ruta.startsWith(GestionSecurityConfig.API)) {
            return null;
        }
        Map<String, Object> pagina = new HashMap<>();
        pagina.put("estado", estado.value());
        pagina.put("mensaje", mensajeDe(estado));
        pagina.put("rolPanel", rolDeLaSesion());
        return new ModelAndView(GestionPaginasAdvice.VISTA_ERROR, pagina, estado);
    }

    private static String mensajeDe(HttpStatus estado) {
        return switch (estado) {
            case NOT_FOUND -> "Lo que buscas no existe o ya no está disponible";
            case METHOD_NOT_ALLOWED -> "Esta dirección no se puede abrir así. Vuelve al panel y usa sus botones";
            case CONTENT_TOO_LARGE -> "La foto es demasiado grande: el máximo es " + TAMANYO_MAXIMO
                    + ". Vuelve atrás y elige otra";
            case FORBIDDEN -> "No tienes permiso para hacer esto";
            default -> "Se ha producido un error inesperado";
        };
    }

    /** El rol para la barra de navegación, si la sesión sigue abierta. */
    private static String rolDeLaSesion() {
        Authentication autenticacion = SecurityContextHolder.getContext().getAuthentication();
        return autenticacion != null && autenticacion.getPrincipal() instanceof UsuarioPrincipal usuario
                ? usuario.getRol().name()
                : null;
    }
}
