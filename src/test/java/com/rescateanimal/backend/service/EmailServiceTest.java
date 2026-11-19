package com.rescateanimal.backend.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Lo que compone EmailService, sea cual sea el proveedor, y que un fallo de
 * envío no salga de aquí: la solicitud que lo provocó ya está hecha.
 */
@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class EmailServiceTest {

    private static final String BASE = "https://animalia.test";
    /** La página del enlace: la base más la ruta fija, que no cambia (App Links). */
    private static final String URL = BASE + "/restablecer-password";
    private static final String DESTINATARIO = "destinataria.de.prueba@example.com";

    @Mock
    private EmailSender emailSender;

    @Test
    @DisplayName("El correo de recuperación lleva el enlace con el token codificado, en texto y en HTML con el nombre escapado")
    void componeElCorreoDeRecuperacion() {
        new EmailService(emailSender, BASE, true).enviarEnlaceRecuperacion(DESTINATARIO, "<b>Ana</b>", "a+b/c=");

        ArgumentCaptor<CorreoSaliente> correo = ArgumentCaptor.forClass(CorreoSaliente.class);
        verify(emailSender).enviar(correo.capture());
        CorreoSaliente enviado = correo.getValue();
        String enlace = URL + "?token=a%2Bb%2Fc%3D";
        assertThat(enviado.tipo()).isEqualTo(CorreoSaliente.Tipo.RECUPERACION_PASSWORD);
        assertThat(enviado.para()).isEqualTo(DESTINATARIO);
        assertThat(enviado.asunto()).isEqualTo("Recupera tu contraseña");
        assertThat(enviado.texto()).contains(enlace).contains("Hola <b>Ana</b>:");
        assertThat(enviado.html()).contains("<a href=\"" + enlace + "\">")
                .contains("Hola &lt;b&gt;Ana&lt;/b&gt;:")
                .doesNotContain("<b>Ana</b>");
    }

    /*
     * El caso peligroso no es la negrita, sino un enlace: sin escapar, quien se
     * registrara con este nombre recibiría —o haría recibir a otro— un correo
     * legítimo de la plataforma con un enlace suyo dentro.
     */
    @Test
    @DisplayName("Un nombre con <b> y <a href> llega escapado al HTML: el único enlace es el de restablecer")
    void unNombreConEnlaceNoLlegaComoEnlace() {
        String nombre = "<b>Ana</b> <a href=\"https://suplantacion.example/\">pulsa aqui</a>";

        new EmailService(emailSender, BASE, true).enviarEnlaceRecuperacion(DESTINATARIO, nombre, "t");

        ArgumentCaptor<CorreoSaliente> correo = ArgumentCaptor.forClass(CorreoSaliente.class);
        verify(emailSender).enviar(correo.capture());
        String html = correo.getValue().html();
        assertThat(html)
                .contains("Hola &lt;b&gt;Ana&lt;/b&gt; &lt;a href=&quot;https://suplantacion.example/&quot;&gt;"
                        + "pulsa aqui&lt;/a&gt;:")
                .doesNotContain("<b>")
                .doesNotContain("<a href=\"https://suplantacion.example/\">");
        assertThat(html.split("<a ", -1)).as("enlaces en el HTML").hasSize(2);
        assertThat(html).contains("<a href=\"" + URL + "?token=t\">");
        // En el texto plano no hay nada que interpretar: va tal cual.
        assertThat(correo.getValue().texto()).contains("Hola " + nombre + ":");
    }

    @Test
    @DisplayName("La base del enlace sale de la propiedad y lleva siempre la misma ruta, aunque la base acabe en barra")
    void laBaseSaleDeLaPropiedad() {
        new EmailService(emailSender, " http://localhost:8081/ ", false).enviarEnlaceRecuperacion(DESTINATARIO, "Ana", "t");

        ArgumentCaptor<CorreoSaliente> correo = ArgumentCaptor.forClass(CorreoSaliente.class);
        verify(emailSender).enviar(correo.capture());
        assertThat(correo.getValue().texto()).contains("\nhttp://localhost:8081/restablecer-password?token=t\n");
        assertThat(correo.getValue().html()).contains("<a href=\"http://localhost:8081/restablecer-password?token=t\">");
    }

    @Test
    @DisplayName("Sin base del enlace no arranca, en ningún perfil, y el mensaje nombra la variable")
    void sinBaseNoArranca() {
        for (String vacia : new String[]{null, "", "   "}) {
            assertThatThrownBy(() -> new EmailService(emailSender, vacia, false))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("APP_URL_PUBLICA");
        }
    }

    @Test
    @DisplayName("Si se exige https, una base que no empieza por https:// no arranca, y el mensaje no enseña el valor")
    void sinHttpsNoArrancaSiSeExige() {
        for (String base : new String[]{"http://enlace-sin-cifrar.test", "enlace-sin-cifrar.test", "HTTP://enlace-sin-cifrar.test"}) {
            assertThatThrownBy(() -> new EmailService(emailSender, base, true))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("APP_URL_PUBLICA")
                    .hasMessageContaining("https://")
                    .hasMessageNotContaining("enlace-sin-cifrar");
        }
    }

    @Test
    @DisplayName("Una base con ruta —la dirección entera pegada—, query, fragmento, credenciales o sin dominio no arranca, sin enseñar el valor")
    void soloEsquemaYDominio() {
        for (String base : new String[]{"https://animalia.test/restablecer-password", "https://animalia.test/app",
                "https://animalia.test?origen=correo", "https://animalia.test#inicio", "https://", "https:///animalia.test",
                "https://anim alia.test", "animalia.test:8081", "https://usuario:clave@animalia.test"}) {
            assertThatThrownBy(() -> new EmailService(emailSender, base, false)).as(base)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("APP_URL_PUBLICA")
                    .hasMessageNotContaining("animalia")
                    .hasNoCause();
        }
        assertThatCode(() -> new EmailService(emailSender, "https://animalia.test:8443", true)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Sin exigir https —fuera de prod—, la base http de desarrollo vale")
    void httpValeFueraDeProd() {
        assertThatCode(() -> new EmailService(emailSender, "http://localhost:8081", false)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Si el proveedor no lo acepta, no sale ninguna excepción")
    void unRechazoNoSePropaga() {
        when(emailSender.enviar(any())).thenReturn(false);

        assertThatCode(() -> new EmailService(emailSender, BASE, true).enviarEnlaceRecuperacion(DESTINATARIO, "Ana", "t"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Tampoco un error que el EmailSender no esperaba, y el log no lleva la dirección")
    void unErrorInesperadoNoSePropaga(CapturedOutput salida) {
        when(emailSender.enviar(any())).thenThrow(new IllegalStateException("fallo con " + DESTINATARIO));

        assertThatCode(() -> new EmailService(emailSender, BASE, true).enviarEnlaceRecuperacion(DESTINATARIO, "Ana", "t"))
                .doesNotThrowAnyException();
        assertThat(salida).contains("Fallo inesperado al enviar el correo RECUPERACION_PASSWORD: IllegalStateException")
                .doesNotContain(DESTINATARIO);
    }
}
