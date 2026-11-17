package com.rescateanimal.backend.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Los correos que envía la plataforma: qué dicen y a quién van. De momento solo
 * el enlace de recuperación de contraseña (RF-17).
 *
 * Por dónde salen no es asunto de esta clase: lo decide el EmailSender del
 * perfil activo —SMTP contra Mailpit fuera de producción, Resend en prod—.
 */
@Slf4j
@Service
public class EmailService {

    /** La variable de entorno de la base del enlace en producción. */
    static final String VARIABLE_URL_PUBLICA = "APP_URL_PUBLICA";

    /**
     * La ruta del enlace: la de PaginaRestablecerController. Va con el mismo
     * literal y no con su constante porque un servicio no depende de un
     * controller; que coinciden lo comprueba PaginaRestablecerTest abriendo el
     * enlace que sale de aquí. No cambia: es la de los correos ya enviados y la
     * que la app abrirá como App Link.
     */
    static final String RUTA_RESTABLECER = "/restablecer-password";

    private final EmailSender emailSender;
    private final String urlRestablecer;

    /**
     * @param urlPublica  la base del enlace, sin ruta: app.web.url-publica
     * @param exigirHttps app.web.exigir-https, que solo prod activa
     */
    public EmailService(EmailSender emailSender,
                        @Value("${app.web.url-publica:http://localhost:8081}") String urlPublica,
                        @Value("${app.web.exigir-https:false}") boolean exigirHttps) {
        this.emailSender = emailSender;
        this.urlRestablecer = baseDelEnlace(urlPublica, exigirHttps) + RUTA_RESTABLECER;
    }

    /**
     * La base del enlace, sin la barra final si la trae.
     *
     * NO ARRANCA SIN ELLA, en ningún perfil: el enlace saldría sin dirección y no
     * abriría nada. Y en prod tiene que empezar por https://: un enlace http
     * llevaría el token sin cifrar (RNF-04), y quien lo capturara en la red podría
     * cambiar la contraseña antes que su dueño. El mensaje nombra la variable,
     * nunca su valor, como el de ResendEmailSender.
     */
    static String baseDelEnlace(String urlPublica, boolean exigirHttps) {
        String base = urlPublica == null ? "" : urlPublica.strip();
        if (base.isEmpty()) {
            throw new IllegalStateException("Falta la variable " + VARIABLE_URL_PUBLICA + ": la base pública de la "
                    + "aplicación, sin ruta (https://<dominio>), a la que apunta el enlace del correo de recuperación");
        }
        if (exigirHttps && !base.startsWith("https://")) {
            throw new IllegalStateException("La variable " + VARIABLE_URL_PUBLICA + " no empieza por https://: el "
                    + "enlace del correo de recuperación llevaría el token sin cifrar (RNF-04)");
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        // Solo esquema, dominio y, si acaso, puerto. Una ruta —sobre todo la
        // propia /restablecer-password, si se pega la dirección entera—, una query
        // o un fragmento darían un enlace roto, y nadie lo notaría hasta que un
        // usuario abriera el correo. Sin la causa: su mensaje lleva el valor.
        if (!esSoloOrigen(base)) {
            throw new IllegalStateException("La variable " + VARIABLE_URL_PUBLICA + " no es una base válida: tiene "
                    + "que ser solo el esquema y el dominio, sin ruta, query ni fragmento (https://<dominio>)");
        }
        return base;
    }

    private static boolean esSoloOrigen(String base) {
        try {
            URI uri = new URI(base);
            return uri.getScheme() != null && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawPath().isEmpty()
                    && uri.getRawQuery() == null && uri.getRawFragment() == null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * Envía el enlace con el token de restablecimiento.
     *
     * Se ejecuta fuera del hilo de la petición (@Async) a propósito. Si el envío
     * fuera síncrono, la petición tardaría lo que tarde el proveedor cuando la
     * cuenta existe y volvería de inmediato cuando no: esa diferencia de tiempo
     * es medible y permitiría enumerar los emails registrados por mucho que la
     * respuesta sea siempre 204.
     *
     * Por el mismo motivo un fallo de envío no se propaga: el endpoint debe
     * responder igual funcione o no el proveedor, y la solicitud ya aceptada no
     * se deshace. El EmailSender registra el fallo; aquí solo se protege de lo
     * que no hubiera previsto.
     */
    @Async("tareasEnSegundoPlano")
    public void enviarEnlaceRecuperacion(String destinatario, String nombre, String token) {
        String enlace = urlRestablecer + "?token=" + URLEncoder.encode(token, StandardCharsets.UTF_8);

        String texto = """
                Hola %s:

                Has solicitado restablecer la contraseña de tu cuenta en la plataforma
                de rescate animal. Abre este enlace para elegir una nueva:

                %s

                El enlace caduca en una hora y solo puede usarse una vez.
                Si no has sido tú, ignora este mensaje: tu contraseña no ha cambiado.
                """.formatted(nombre, enlace);

        // El nombre lo escribió el usuario: en el HTML va escapado, o un nombre
        // con etiquetas acabaría interpretado dentro del correo.
        String html = """
                <p>Hola %s:</p>
                <p>Has solicitado restablecer la contraseña de tu cuenta en la plataforma
                de rescate animal. Abre este enlace para elegir una nueva:</p>
                <p><a href="%s">Elegir una contraseña nueva</a></p>
                <p>El enlace caduca en una hora y solo puede usarse una vez.
                Si no has sido tú, ignora este mensaje: tu contraseña no ha cambiado.</p>
                """.formatted(HtmlUtils.htmlEscape(nombre), HtmlUtils.htmlEscape(enlace));

        CorreoSaliente correo = new CorreoSaliente(CorreoSaliente.Tipo.RECUPERACION_PASSWORD,
                destinatario, "Recupera tu contraseña", html, texto);
        try {
            emailSender.enviar(correo);
        } catch (RuntimeException e) {
            log.error("Fallo inesperado al enviar el correo {}: {}", correo.tipo(), e.getClass().getSimpleName());
        }
    }
}
