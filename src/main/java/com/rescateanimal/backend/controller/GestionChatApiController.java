package com.rescateanimal.backend.controller;

import com.rescateanimal.backend.dto.request.EnviarMensajeRequest;
import com.rescateanimal.backend.dto.response.MensajeResponse;
import com.rescateanimal.backend.security.UsuarioPrincipal;
import com.rescateanimal.backend.service.ChatService;
import com.rescateanimal.backend.service.MensajeService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * El JSON del chat del panel web: lo consulta cada 5 s el JS de la página del
 * chat, que no abre ningún WebSocket.
 *
 * VA POR LA CADENA DEL PANEL, no por la de la API: con la sesión de la cookie y
 * con CSRF en los dos POST (el JS manda el token en la cabecera). Sin sesión
 * responde 401, no la página de login.
 *
 * NO HAY NINGUNA REGLA AQUÍ: leer y escribir son ChatService y MensajeService,
 * los mismos de GET y POST /api/chats/{id}/mensajes y del envío por STOMP. Que
 * quien escribe participe en el chat lo comprueban ellos (403 CHAT_AJENO), y
 * MensajeService.enviar publica además el mensaje en /topic/chat/{id}, así que
 * el ciudadano lo recibe en la app en tiempo real igual que si lo hubiera
 * escrito otro móvil.
 *
 * Está fuera de controller/gestion a propósito: sus errores son los de la API
 * (GlobalExceptionHandler, en JSON), no las páginas de error del panel.
 */
@RestController
@RequestMapping("/gestion/api/chats")
@PreAuthorize("hasRole('PROTECTORA')")
@RequiredArgsConstructor
public class GestionChatApiController {

    private final ChatService chatService;
    private final MensajeService mensajeService;

    /** Los mensajes posteriores a `desde`, del más antiguo al más nuevo. */
    @GetMapping("/{id}/mensajes")
    public ResponseEntity<List<MensajeResponse>> nuevos(@PathVariable Long id,
                                                        @RequestParam(defaultValue = "0") long desde,
                                                        @AuthenticationPrincipal UsuarioPrincipal usuario) {
        return ResponseEntity.ok(chatService.mensajesPosteriores(id, usuario.getId(), desde));
    }

    @PostMapping("/{id}/mensajes")
    public ResponseEntity<MensajeResponse> enviar(@PathVariable Long id,
                                                  @Valid @RequestBody EnviarMensajeRequest peticion,
                                                  @AuthenticationPrincipal UsuarioPrincipal usuario) {
        return ResponseEntity.status(HttpStatus.CREATED).body(mensajeService.enviar(id, usuario.getId(), peticion));
    }

    @PostMapping("/{id}/leidos")
    public ResponseEntity<Void> leidos(@PathVariable Long id, @AuthenticationPrincipal UsuarioPrincipal usuario) {
        mensajeService.marcarLeidos(id, usuario.getId());
        return ResponseEntity.noContent().build();
    }
}
