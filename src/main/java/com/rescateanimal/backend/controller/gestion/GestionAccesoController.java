package com.rescateanimal.backend.controller.gestion;

import com.rescateanimal.backend.config.GestionSecurityConfig;
import com.rescateanimal.backend.security.UsuarioPrincipal;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Map;

/**
 * Entrada al panel web: la página de login, la raíz y la de acceso denegado.
 *
 * El POST del login y el del logout no están aquí: los atiende Spring Security
 * en la cadena del panel (GestionSecurityConfig), con CSRF.
 */
@Controller
public class GestionAccesoController {

    /**
     * Lo que dice la página de login para cada código con el que vuelve. Es una
     * lista cerrada a propósito: el parámetro llega en la URL y cualquiera puede
     * escribir otro, que se queda en el mensaje genérico. Nada de la URL se
     * pinta tal cual.
     */
    static final Map<String, String> MENSAJES = Map.ofEntries(
            Map.entry("CREDENCIALES_INVALIDAS", "Email o contraseña incorrectos."),
            Map.entry("CUENTA_BLOQUEADA", "Tu cuenta ha sido bloqueada por un administrador."),
            Map.entry("PROTECTORA_PENDIENTE", "Tu protectora está pendiente de verificación por un administrador."),
            Map.entry("PROTECTORA_RECHAZADA", "La solicitud de tu protectora ha sido rechazada."),
            Map.entry("SIN_ACCESO_AL_PANEL",
                    "El panel de gestión es solo para protectoras y administradores. Usa la app."),
            Map.entry("DEMASIADOS_INTENTOS", "Demasiados intentos. Inténtalo de nuevo en unos minutos."),
            Map.entry("PASSWORD_CAMBIADA", "Tu contraseña ha cambiado. Vuelve a entrar."),
            Map.entry("INACTIVIDAD", "La sesión se ha cerrado tras 30 minutos sin actividad."),
            Map.entry("SIN_CUENTA", "La sesión se ha cerrado."));

    static final String MENSAJE_GENERICO = "No se ha podido entrar. Inténtalo de nuevo.";

    @GetMapping(GestionSecurityConfig.LOGIN)
    public String login(@RequestParam(required = false) String error,
                        @RequestParam(required = false) String salida,
                        @AuthenticationPrincipal UsuarioPrincipal usuario,
                        Model modelo) {
        if (usuario != null) {
            return "redirect:" + GestionSecurityConfig.inicioDe(usuario.getRol());
        }
        if (error != null) {
            modelo.addAttribute("error", MENSAJES.getOrDefault(error, MENSAJE_GENERICO));
        }
        modelo.addAttribute("salida", salida != null);
        return "gestion/login";
    }

    /** La raíz lleva al inicio de cada rol. Sin sesión, la cadena manda al login. */
    @GetMapping({GestionSecurityConfig.RAIZ, GestionSecurityConfig.RAIZ + "/"})
    public String raiz(@AuthenticationPrincipal UsuarioPrincipal usuario) {
        return "redirect:" + GestionSecurityConfig.inicioDe(usuario.getRol());
    }

    /**
     * Adonde reenvía la cadena un 403: un rol que no es el de la ruta o una
     * petición sin token CSRF. Sin método fijo, porque el reenvío conserva el
     * de la petición rechazada, que puede ser un POST.
     */
    @RequestMapping(GestionSecurityConfig.ACCESO_DENEGADO)
    public String accesoDenegado(Model modelo, HttpServletResponse response) {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        modelo.addAttribute("estado", HttpStatus.FORBIDDEN.value());
        modelo.addAttribute("mensaje", "No tienes permiso para hacer esto. Si venías de un formulario, "
                + "vuelve a cargar la página e inténtalo otra vez.");
        return GestionPaginasAdvice.VISTA_ERROR;
    }
}
