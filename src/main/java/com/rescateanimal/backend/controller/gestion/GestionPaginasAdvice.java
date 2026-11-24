package com.rescateanimal.backend.controller.gestion;

import com.rescateanimal.backend.exception.AlertaAjenaException;
import com.rescateanimal.backend.exception.AnimalAjenoException;
import com.rescateanimal.backend.exception.AutobloqueoException;
import com.rescateanimal.backend.exception.ChatAjenoException;
import com.rescateanimal.backend.exception.CuentaNoAutorizadaException;
import com.rescateanimal.backend.exception.FotoNoValidaException;
import com.rescateanimal.backend.exception.FotoUrlNoValidaException;
import com.rescateanimal.backend.exception.LimiteFotosAlcanzadoException;
import com.rescateanimal.backend.exception.OperacionNoPermitidaException;
import com.rescateanimal.backend.exception.ParametrosInvalidosException;
import com.rescateanimal.backend.exception.ResourceNotFoundException;
import com.rescateanimal.backend.security.UsuarioPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Lo común a las páginas del panel web (los controllers de este paquete): el
 * rol para la barra de navegación y los errores como página HTML.
 *
 * VA ANTES QUE GlobalExceptionHandler, que es el de la API y responde JSON a
 * cualquier controller. Este se limita a los del panel (basePackageClasses), y
 * con la máxima prioridad, así que para ellos gana; los de la API no lo ven. El
 * JSON del panel (GestionChatApiController) está fuera de este paquete a
 * propósito: sus errores son los de la API, en JSON.
 *
 * LOS CÓDIGOS SON LOS DE LA API: 403 para lo ajeno o lo no autorizado, 404 para
 * lo que no existe, 400 para lo que no es válido. El mensaje es el de la
 * excepción de negocio, que ya está pensado para quien usa la aplicación; un
 * error no previsto se queda en el log y la página dice solo que algo falló.
 */
@Slf4j
@ControllerAdvice(basePackageClasses = GestionPaginasAdvice.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GestionPaginasAdvice {

    static final String VISTA_ERROR = "gestion/error";

    /** PROTECTORA o ADMIN, para la barra; null en las páginas sin sesión. */
    @ModelAttribute("rolPanel")
    public String rolPanel(@AuthenticationPrincipal UsuarioPrincipal usuario) {
        return usuario == null ? null : usuario.getRol().name();
    }

    @ExceptionHandler({AnimalAjenoException.class, ChatAjenoException.class, AlertaAjenaException.class,
            AutobloqueoException.class, CuentaNoAutorizadaException.class})
    public String prohibido(RuntimeException ex, Model modelo, HttpServletResponse response) {
        return pagina(HttpStatus.FORBIDDEN, ex.getMessage(), modelo, response);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public String sinPermiso(AccessDeniedException ex, Model modelo, HttpServletResponse response) {
        return pagina(HttpStatus.FORBIDDEN, "No tienes permiso para ver esta página", modelo, response);
    }

    @ExceptionHandler({ResourceNotFoundException.class, NoResourceFoundException.class})
    public String noExiste(Exception ex, Model modelo, HttpServletResponse response) {
        return pagina(HttpStatus.NOT_FOUND, "Lo que buscas no existe o ya no está disponible", modelo, response);
    }

    @ExceptionHandler({OperacionNoPermitidaException.class, FotoUrlNoValidaException.class,
            FotoNoValidaException.class, ParametrosInvalidosException.class})
    public String noValido(RuntimeException ex, Model modelo, HttpServletResponse response) {
        return pagina(HttpStatus.BAD_REQUEST, ex.getMessage(), modelo, response);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public String parametro(MethodArgumentTypeMismatchException ex, Model modelo, HttpServletResponse response) {
        return pagina(HttpStatus.BAD_REQUEST, "La dirección de la página no es válida", modelo, response);
    }

    @ExceptionHandler(LimiteFotosAlcanzadoException.class)
    public String cupo(LimiteFotosAlcanzadoException ex, Model modelo, HttpServletResponse response) {
        return pagina(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), modelo, response);
    }

    @ExceptionHandler(Exception.class)
    public String inesperado(Exception ex, Model modelo, HttpServletResponse response) {
        log.error("Fallo no controlado en el panel de gestión", ex);
        return pagina(HttpStatus.INTERNAL_SERVER_ERROR, "Se ha producido un error inesperado", modelo, response);
    }

    private static String pagina(HttpStatus estado, String mensaje, Model modelo, HttpServletResponse response) {
        response.setStatus(estado.value());
        modelo.addAttribute("estado", estado.value());
        modelo.addAttribute("mensaje", mensaje);
        return VISTA_ERROR;
    }
}
