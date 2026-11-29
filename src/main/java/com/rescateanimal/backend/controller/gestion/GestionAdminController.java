package com.rescateanimal.backend.controller.gestion;

import com.rescateanimal.backend.dto.request.BloquearUsuarioRequest;
import com.rescateanimal.backend.dto.request.RechazarProtectoraRequest;
import com.rescateanimal.backend.exception.AutobloqueoException;
import com.rescateanimal.backend.model.enums.Rol;
import com.rescateanimal.backend.security.UsuarioPrincipal;
import com.rescateanimal.backend.service.AdminService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindingResult;
import org.springframework.validation.SmartValidator;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Las páginas del administrador en el panel web: protectoras pendientes,
 * usuarios y reportes.
 *
 * TODO PASA POR AdminService, con sus reglas: nadie se bloquea a sí mismo,
 * bloquear una protectora o rechazar una ACTIVA retira sus animales del
 * catálogo, cada decisión avisa al afectado, y repetir una acción no cambia
 * nada. Los motivos se validan con los mismos DTO que la API. Cada acción es un
 * POST con CSRF y la página la pide confirmar antes de enviarla.
 */
@Controller
@RequestMapping("/gestion/admin")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class GestionAdminController {

    static final int USUARIOS_POR_PAGINA = 20;

    private final AdminService adminService;
    private final SmartValidator validador;

    @GetMapping
    public String inicio() {
        return "redirect:/gestion/admin/protectoras";
    }

    // ------------------------------------------------------------ Protectoras

    @GetMapping("/protectoras")
    public String protectoras(Model modelo) {
        modelo.addAttribute("pendientes", adminService.listarPendientes());
        return "gestion/admin/protectoras";
    }

    @PostMapping("/protectoras/{id}/aprobar")
    public String aprobar(@PathVariable Long id, @AuthenticationPrincipal UsuarioPrincipal admin,
                          RedirectAttributes siguiente) {
        String nombre = adminService.aprobarProtectora(id, admin.getId()).getNombreOrganizacion();
        siguiente.addFlashAttribute("ok", "«" + nombre + "» ya está verificada.");
        return "redirect:/gestion/admin/protectoras";
    }

    @PostMapping("/protectoras/{id}/rechazar")
    public String rechazar(@PathVariable Long id, @RequestParam(required = false) String motivo,
                           @AuthenticationPrincipal UsuarioPrincipal admin, RedirectAttributes siguiente) {
        RechazarProtectoraRequest peticion = new RechazarProtectoraRequest(motivo);
        String error = primerError(peticion);
        if (error != null) {
            siguiente.addFlashAttribute("fallo", "No se ha rechazado: " + error + ".");
        } else {
            String nombre = adminService.rechazarProtectora(id, peticion.getMotivo(), admin.getId())
                    .getNombreOrganizacion();
            siguiente.addFlashAttribute("ok", "«" + nombre + "» ha quedado rechazada.");
        }
        return "redirect:/gestion/admin/protectoras";
    }

    // --------------------------------------------------------------- Usuarios

    /**
     * Búsqueda por nombre o email (texto), rol y estado, combinables y todos
     * opcionales. activo vacío son todos, no los bloqueados.
     */
    @GetMapping("/usuarios")
    public String usuarios(@RequestParam(required = false) String texto,
                           @RequestParam(required = false) Rol rol,
                           @RequestParam(required = false) Boolean activo,
                           @RequestParam(defaultValue = "0") int pagina,
                           Model modelo) {
        modelo.addAttribute("pagina", adminService.listarUsuarios(rol, activo, texto,
                PageRequest.of(Math.max(0, pagina), USUARIOS_POR_PAGINA)));
        modelo.addAttribute("texto", texto);
        modelo.addAttribute("rol", rol);
        modelo.addAttribute("activo", activo);
        modelo.addAttribute("roles", Rol.values());
        return "gestion/admin/usuarios";
    }

    @PostMapping("/usuarios/{id}/bloquear")
    public String bloquear(@PathVariable Long id, @RequestParam(required = false) String motivo,
                           @RequestParam(required = false) String texto,
                           @AuthenticationPrincipal UsuarioPrincipal admin, RedirectAttributes siguiente) {
        BloquearUsuarioRequest peticion = new BloquearUsuarioRequest(motivo);
        String error = primerError(peticion);
        if (error != null) {
            siguiente.addFlashAttribute("fallo", "No se ha bloqueado: " + error + ".");
        } else {
            try {
                String nombre = adminService.bloquear(id, peticion.getMotivo(), admin.getId()).getNombre();
                siguiente.addFlashAttribute("ok", nombre + " ha quedado bloqueado.");
            } catch (AutobloqueoException e) {
                siguiente.addFlashAttribute("fallo", e.getMessage());
            }
        }
        return volverAUsuarios(texto, siguiente);
    }

    @PostMapping("/usuarios/{id}/desbloquear")
    public String desbloquear(@PathVariable Long id, @RequestParam(required = false) String texto,
                              @AuthenticationPrincipal UsuarioPrincipal admin, RedirectAttributes siguiente) {
        String nombre = adminService.desbloquear(id, admin.getId()).getNombre();
        siguiente.addFlashAttribute("ok", nombre + " vuelve a tener acceso.");
        return volverAUsuarios(texto, siguiente);
    }

    // --------------------------------------------------------------- Reportes

    @GetMapping("/reportes")
    public String reportes(Model modelo) {
        modelo.addAttribute("reportes", adminService.listarReportesPendientes());
        return "gestion/admin/reportes";
    }

    @PostMapping("/reportes/{id}/resolver")
    public String resolver(@PathVariable Long id, @AuthenticationPrincipal UsuarioPrincipal admin,
                           RedirectAttributes siguiente) {
        adminService.resolverReporte(id, admin.getId());
        siguiente.addFlashAttribute("ok", "Reporte marcado como revisado.");
        return "redirect:/gestion/admin/reportes";
    }

    // ------------------------------------------------------------------ Apoyo

    /** El primer mensaje de las validaciones del DTO, o null si es válido. */
    private String primerError(Object peticion) {
        BindingResult errores = new BeanPropertyBindingResult(peticion, "peticion");
        validador.validate(peticion, errores);
        return errores.hasErrors() ? errores.getAllErrors().get(0).getDefaultMessage() : null;
    }

    /** De vuelta a la búsqueda que había; el texto va como parámetro, no se pinta en la URL a mano. */
    private static String volverAUsuarios(String texto, RedirectAttributes siguiente) {
        if (texto != null && !texto.isBlank()) {
            siguiente.addAttribute("texto", texto);
        }
        return "redirect:/gestion/admin/usuarios";
    }
}
