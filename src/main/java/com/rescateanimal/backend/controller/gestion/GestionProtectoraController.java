package com.rescateanimal.backend.controller.gestion;

import com.rescateanimal.backend.dto.request.ActualizarAnimalRequest;
import com.rescateanimal.backend.dto.request.CrearAnimalRequest;
import com.rescateanimal.backend.dto.response.AnimalAdopcionResponse;
import com.rescateanimal.backend.dto.response.MensajeResponse;
import com.rescateanimal.backend.exception.FotoNoValidaException;
import com.rescateanimal.backend.exception.LimiteFotosAlcanzadoException;
import com.rescateanimal.backend.model.enums.Tamanyo;
import com.rescateanimal.backend.security.UsuarioPrincipal;
import com.rescateanimal.backend.service.AnimalAdopcionService;
import com.rescateanimal.backend.service.ChatService;
import com.rescateanimal.backend.service.GestionAnimalesService;
import com.rescateanimal.backend.service.ProtectoraPanelService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.validation.SmartValidator;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Las páginas de la protectora en el panel web: sus animales, los interesados
 * y el chat.
 *
 * TODO ES SOBRE LA PROPIA PROTECTORA, como en /api/protectoras/panel: ninguna
 * ruta lleva el id de la protectora, que sale de la sesión. Las que llevan el id
 * de un animal o de un chat lo pasan al service junto con el usuario, y es el
 * service el que comprueba que sea suyo (AnimalAjenoException,
 * ChatAjenoException: 403), igual que para la API. Cambiar el id de la URL no
 * da acceso a nada de otra protectora.
 *
 * Que la protectora siga ACTIVA lo comprueba en cada petición
 * VigenciaSesionGestionFilter, y el rol, la cadena y este @PreAuthorize.
 */
@Controller
@RequestMapping("/gestion/protectora")
@PreAuthorize("hasRole('PROTECTORA')")
@RequiredArgsConstructor
public class GestionProtectoraController {

    static final int ANIMALES_POR_PAGINA = 20;
    /** Los mensajes que se pintan al abrir un chat; los nuevos los trae el JS. */
    static final int MENSAJES_INICIALES = 50;
    /**
     * Lo que se pone en fotoUrl mientras se valida el formulario con un archivo:
     * la regla "la foto es obligatoria" del DTO tiene que ver que hay una. Nunca
     * se guarda: GestionAnimalesService la sustituye por la ruta de la subida.
     */
    private static final String FOTO_POR_SUBIR = "/fotos/por-subir";

    private final ProtectoraPanelService protectoraPanelService;
    private final AnimalAdopcionService animalAdopcionService;
    private final GestionAnimalesService gestionAnimalesService;
    private final ChatService chatService;
    private final SmartValidator validador;

    @ModelAttribute("tamanyos")
    public Tamanyo[] tamanyos() {
        return Tamanyo.values();
    }

    @GetMapping
    public String inicio() {
        return "redirect:/gestion/protectora/animales";
    }

    // --------------------------------------------------------------- Animales

    @GetMapping("/animales")
    public String animales(@RequestParam(defaultValue = "0") int pagina,
                           @AuthenticationPrincipal UsuarioPrincipal usuario, Model modelo) {
        modelo.addAttribute("pagina", protectoraPanelService.animales(usuario.getId(),
                PageRequest.of(Math.max(0, pagina), ANIMALES_POR_PAGINA)));
        return "gestion/protectora/animales";
    }

    @GetMapping("/animales/nuevo")
    public String nuevo(Model modelo) {
        modelo.addAttribute("animal", new CrearAnimalRequest());
        modelo.addAttribute("accion", "/gestion/protectora/animales");
        return "gestion/protectora/animal";
    }

    @PostMapping("/animales")
    public String publicar(@ModelAttribute("animal") CrearAnimalRequest animal, BindingResult errores,
                           @RequestParam(name = "foto", required = false) MultipartFile foto,
                           @AuthenticationPrincipal UsuarioPrincipal usuario,
                           Model modelo, RedirectAttributes siguiente) throws IOException {
        byte[] archivo = bytesDe(foto);
        animal.setFotoUrl(archivo == null ? null : FOTO_POR_SUBIR);
        validador.validate(animal, errores);
        modelo.addAttribute("accion", "/gestion/protectora/animales");
        if (errores.hasErrors()) {
            return "gestion/protectora/animal";
        }
        try {
            AnimalAdopcionResponse creado = gestionAnimalesService.publicar(animal, archivo, usuario.getId());
            siguiente.addFlashAttribute("ok", "«" + creado.getNombre() + "» ya está en el catálogo.");
            return "redirect:/gestion/protectora/animales";
        } catch (FotoNoValidaException | LimiteFotosAlcanzadoException e) {
            errores.rejectValue("fotoUrl", "foto", e.getMessage());
            return "gestion/protectora/animal";
        }
    }

    @GetMapping("/animales/{id}/editar")
    public String editar(@PathVariable Long id, @AuthenticationPrincipal UsuarioPrincipal usuario, Model modelo) {
        AnimalAdopcionResponse actual = animalAdopcionService.dePropietaria(id, usuario.getId());
        modelo.addAttribute("animal", new ActualizarAnimalRequest(actual.getNombre(), actual.getEspecie(),
                actual.getTamanyo(), actual.getDescripcion(), actual.getFotoUrl(), actual.getZonaGeografica()));
        modelo.addAttribute("actual", actual);
        modelo.addAttribute("accion", "/gestion/protectora/animales/" + id);
        return "gestion/protectora/animal";
    }

    @PostMapping("/animales/{id}")
    public String actualizar(@PathVariable Long id,
                             @ModelAttribute("animal") ActualizarAnimalRequest animal, BindingResult errores,
                             @RequestParam(name = "foto", required = false) MultipartFile foto,
                             @AuthenticationPrincipal UsuarioPrincipal usuario,
                             Model modelo, RedirectAttributes siguiente) throws IOException {
        // Primero la propiedad: a un animal ajeno no se le enseña ni el formulario.
        AnimalAdopcionResponse actual = animalAdopcionService.dePropietaria(id, usuario.getId());
        byte[] archivo = bytesDe(foto);
        // La foto que se valida es la que quedará: la nueva o la de siempre. La
        // del formulario no cuenta; no hay ningún campo para ella.
        animal.setFotoUrl(archivo == null ? actual.getFotoUrl() : FOTO_POR_SUBIR);
        validador.validate(animal, errores);
        modelo.addAttribute("actual", actual);
        modelo.addAttribute("accion", "/gestion/protectora/animales/" + id);
        if (errores.hasErrors()) {
            return "gestion/protectora/animal";
        }
        try {
            gestionAnimalesService.actualizar(id, animal, archivo, usuario.getId());
            siguiente.addFlashAttribute("ok", "Cambios guardados.");
            return "redirect:/gestion/protectora/animales";
        } catch (FotoNoValidaException | LimiteFotosAlcanzadoException e) {
            errores.rejectValue("fotoUrl", "foto", e.getMessage());
            return "gestion/protectora/animal";
        }
    }

    /** RETIRADO es definitivo: la página lo pide confirmar antes de enviar. */
    @PostMapping("/animales/{id}/retirar")
    public String retirar(@PathVariable Long id, @AuthenticationPrincipal UsuarioPrincipal usuario,
                          RedirectAttributes siguiente) {
        animalAdopcionService.retirar(id, usuario.getId());
        siguiente.addFlashAttribute("ok", "Animal retirado del catálogo.");
        return "redirect:/gestion/protectora/animales";
    }

    // ------------------------------------------------------------ Interesados

    @GetMapping("/interesados")
    public String interesados(@AuthenticationPrincipal UsuarioPrincipal usuario, Model modelo) {
        modelo.addAttribute("solicitudes", protectoraPanelService.solicitudes(usuario.getId()));
        return "gestion/protectora/interesados";
    }

    // ------------------------------------------------------------------ Chats

    @GetMapping("/chats")
    public String chats(@AuthenticationPrincipal UsuarioPrincipal usuario, Model modelo) {
        modelo.addAttribute("chats", chatService.listarMisChats(usuario.getId()));
        return "gestion/protectora/chats";
    }

    @GetMapping("/chats/{id}")
    public String chat(@PathVariable Long id, @AuthenticationPrincipal UsuarioPrincipal usuario, Model modelo) {
        modelo.addAttribute("chat", chatService.detalle(id, usuario.getId()));
        // El histórico llega del más reciente al más antiguo; en pantalla, al revés.
        List<MensajeResponse> mensajes = new ArrayList<>(chatService.historico(id, usuario.getId(),
                PageRequest.of(0, MENSAJES_INICIALES)).getContent());
        java.util.Collections.reverse(mensajes);
        modelo.addAttribute("mensajes", mensajes);
        modelo.addAttribute("ultimoId", mensajes.isEmpty() ? 0 : mensajes.get(mensajes.size() - 1).getId());
        modelo.addAttribute("yo", usuario.getId());
        return "gestion/protectora/chat";
    }

    private static byte[] bytesDe(MultipartFile foto) throws IOException {
        return foto == null || foto.isEmpty() ? null : foto.getBytes();
    }
}
