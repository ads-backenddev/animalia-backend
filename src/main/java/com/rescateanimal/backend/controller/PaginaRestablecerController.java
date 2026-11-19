package com.rescateanimal.backend.controller;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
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
 * dirección que dé la misma página sin sus cabeceras. Su CSS y su JS sí están en
 * static/web/, que es público y no lleva nada más.
 *
 * LAS CUATRO CABECERAS LAS PONE ESTA PÁGINA, y todas existen porque su dirección
 * lleva el token hasta que el script lo borra. La CSP y Referrer-Policy solo las
 * lleva ella; nosniff, todas las respuestas, y Cache-Control, todas también, pero
 * las demás con el valor por defecto de Spring Security:
 *
 * - Referrer-Policy: no-referrer. Sin ella, las peticiones del CSS y del JS —y
 *   cualquier enlace que se siguiera desde aquí— mandarían la dirección entera,
 *   token incluido, en la cabecera Referer, y acabaría en el log de quien la
 *   recibiera.
 * - Content-Security-Policy: solo recursos propios, ni scripts ni estilos en
 *   línea. Si algo llegara a inyectarse en la página, no podría cargar código de
 *   fuera, ni mandar el formulario a otro sitio (form-action), ni cambiar la base
 *   de las direcciones relativas (base-uri), ni enmarcarla en otra web para
 *   engañar al usuario (frame-ancestors). El fetch del script cae en
 *   default-src 'self': solo puede ir a este mismo origen.
 * - Cache-Control: no-store. La dirección con el token sería la clave de la
 *   entrada en la caché del navegador o de cualquier proxy intermedio.
 * - X-Content-Type-Options: nosniff. Spring Security ya la pone en todas las
 *   respuestas; aquí va explícita para que la página no dependa de eso, y Spring
 *   no la duplica (solo escribe las cabeceras que la respuesta no trae).
 *
 * LA RUTA NO CAMBIA. Es la del enlace de los correos ya enviados y la que la app
 * abrirá también como App Link; EmailService la escribe en el enlace con el
 * mismo literal, y las pruebas fijan las dos.
 */
@Controller
public class PaginaRestablecerController {

    /** La ruta del enlace del correo. */
    public static final String RUTA = "/restablecer-password";

    static final String POLITICA_DE_CONTENIDO = "default-src 'self'; script-src 'self'; style-src 'self'; "
            + "font-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'";

    private static final Resource PAGINA = new ClassPathResource("paginas/restablecer-password.html");
    private static final MediaType HTML = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);

    /** GET (y HEAD) /restablecer-password -> 200 */
    @GetMapping(RUTA)
    public ResponseEntity<Resource> pagina() {
        return ResponseEntity.ok()
                .contentType(HTML)
                .header("Referrer-Policy", "no-referrer")
                .header("Content-Security-Policy", POLITICA_DE_CONTENIDO)
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .body(PAGINA);
    }
}
