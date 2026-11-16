package com.rescateanimal.backend.controller;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

import java.nio.charset.StandardCharsets;

/**
 * La página a la que lleva el enlace del correo de recuperación (RF-17): un
 * formulario para elegir la contraseña nueva, que la manda a
 * POST /api/auth/restablecer-password.
 *
 * ES PÚBLICA (SecurityConfig): quien la abre no tiene sesión, solo el token del
 * enlace. El servidor no lee ese token al servir la página —ni siquiera lo
 * recibe como parámetro—: lo lee el script en el navegador, que lo borra de la
 * barra de direcciones y lo manda en el cuerpo del POST.
 *
 * HTML, CSS y JS estáticos y propios, sin plantillas ni nada externo. El HTML no
 * está en static/ a propósito: solo se sirve por aquí, así que no hay otra
 * dirección que dé la misma página. Su CSS y su JS sí están en static/web/, que
 * es público y no lleva nada más.
 *
 * LA RUTA NO CAMBIA. Es la del enlace de los correos ya enviados y la que la app
 * abrirá también como App Link; EmailService la escribe en el enlace con el
 * mismo literal, y las pruebas fijan las dos.
 */
@Controller
public class PaginaRestablecerController {

    /** La ruta del enlace del correo. */
    public static final String RUTA = "/restablecer-password";

    private static final Resource PAGINA = new ClassPathResource("paginas/restablecer-password.html");
    private static final MediaType HTML = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);

    /** GET /restablecer-password -> 200 */
    @GetMapping(RUTA)
    public ResponseEntity<Resource> pagina() {
        return ResponseEntity.ok().contentType(HTML).body(PAGINA);
    }
}
