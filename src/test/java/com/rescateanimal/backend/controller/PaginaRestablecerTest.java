package com.rescateanimal.backend.controller;

import com.rescateanimal.backend.dto.request.RestablecerPasswordRequest;
import com.rescateanimal.backend.dto.validacion.MaximoBytesPassword;
import com.rescateanimal.backend.service.CorreoSaliente;
import com.rescateanimal.backend.service.EmailSender;
import com.rescateanimal.backend.service.EmailService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * La página del enlace del correo de recuperación (GET /restablecer-password)
 * contra el servidor real: se sirve sin autenticar, con su CSS y su JS, sin nada
 * externo, con las mismas reglas de contraseña que el DTO del endpoint y con sus
 * cuatro cabeceras de seguridad, que no se extienden a nada más.
 *
 * Lo que hace el script en el navegador no se puede ejecutar aquí —el proyecto
 * no tiene motor de JavaScript—; lo que sí se fija es lo que tiene que decir
 * para cumplir el contrato: a qué endpoint llama, con qué campos y qué límites.
 */
@ExtendWith(OutputCaptureExtension.class)
@ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "jwt.secret=secreto-solo-para-tests-de-al-menos-32-caracteres-1234567890")
class PaginaRestablecerTest {

    private static final String PAGINA = "/restablecer-password";
    private static final String CSS = "/web/restablecer-password.css";
    private static final String JS = "/web/restablecer-password.js";

    @LocalServerPort
    private int puerto;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    @DisplayName("La página se sirve sin autenticar, en HTML UTF-8, con el formulario y sus dos recursos")
    void seSirveSinAutenticar() throws Exception {
        HttpResponse<String> pagina = get(PAGINA + "?token=un.token.cualquiera");

        assertThat(pagina.statusCode()).isEqualTo(200);
        assertThat(pagina.headers().firstValue("Content-Type")).hasValue("text/html;charset=UTF-8");
        assertThat(pagina.body())
                .contains("<html lang=\"es\">")
                .contains("<form id=\"formulario\"")
                .contains("<link rel=\"stylesheet\" href=\"" + CSS + "\">")
                .contains("<script src=\"" + JS + "\"></script>");
    }

    @Test
    @DisplayName("Su CSS y su JS también se sirven sin autenticar, con su tipo")
    void susRecursosSinAutenticar() throws Exception {
        HttpResponse<String> css = get(CSS);
        HttpResponse<String> js = get(JS);

        assertThat(css.statusCode()).isEqualTo(200);
        assertThat(css.headers().firstValue("Content-Type")).hasValueSatisfying(
                tipo -> assertThat(tipo).startsWith("text/css"));
        assertThat(js.statusCode()).isEqualTo(200);
        assertThat(js.headers().firstValue("Content-Type")).hasValueSatisfying(
                tipo -> assertThat(tipo).contains("javascript"));
    }

    @Test
    @DisplayName("Ni el HTML, ni el CSS, ni el JS cargan nada de fuera: ningún esquema ni dirección //")
    void nadaExterno() throws Exception {
        for (String ruta : new String[]{PAGINA, CSS, JS}) {
            assertThat(get(ruta).body()).as(ruta)
                    .doesNotContain("://")
                    .doesNotContain("\"//")
                    .doesNotContain("'//")
                    .doesNotContain("@import");
        }
        // Y lo que sí carga es todo de /web/: cada src y href del HTML, y ningún
        // url() en el CSS —ni de fuera ni data:—. La defensa de verdad es la CSP;
        // esto avisa antes de que haga falta.
        Matcher recurso = Pattern.compile("(?:src|href)\\s*=\\s*[\"']?([^\"'\\s>]*)").matcher(get(PAGINA).body());
        int recursos = 0;
        while (recurso.find()) {
            assertThat(recurso.group(1)).as("recurso del HTML").startsWith("/web/");
            recursos++;
        }
        assertThat(recursos).as("el CSS y el JS").isEqualTo(2);
        assertThat(get(CSS).body()).doesNotContain("url(");
    }

    @Test
    @DisplayName("HEAD también responde sin autenticar, como lo hacen los analizadores de enlaces de los correos")
    void headSinAutenticar() throws Exception {
        for (String ruta : new String[]{PAGINA + "?token=un.token.cualquiera", CSS, JS}) {
            HttpResponse<Void> cabeza = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + puerto + ruta))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
            assertThat(cabeza.statusCode()).as(ruta).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("El formulario y el script piden lo mismo que RestablecerPasswordRequest, y lo mandan a su endpoint")
    void mismasReglasQueElDto() throws Exception {
        var campo = RestablecerPasswordRequest.class.getDeclaredField("nuevaPassword");
        Size tamanyo = campo.getAnnotation(Size.class);
        assertThat(campo.getAnnotation(NotBlank.class)).isNotNull();
        assertThat(campo.getAnnotation(MaximoBytesPassword.class)).isNotNull();
        assertThat(RestablecerPasswordRequest.class.getDeclaredField("token")).isNotNull();

        // maxlength cuenta caracteres: con 72 no se teclea nada que no quepa en
        // ASCII, y lo que lleve tildes o eñes lo para el script contando bytes.
        String limites = "required minlength=\"" + tamanyo.min() + "\" maxlength=\"" + MaximoBytesPassword.MAXIMO + "\"";
        String html = get(PAGINA).body();
        assertThat(html.split(limites, -1)).as("los dos campos con los límites del DTO").hasSize(3);

        assertThat(get(JS).body())
                .contains("const MINIMO = " + tamanyo.min() + ";")
                .contains("const MAXIMO_BYTES = " + MaximoBytesPassword.MAXIMO + ";")
                .contains("if (new TextEncoder().encode(valor).length > MAXIMO_BYTES) {")
                .contains("const ENDPOINT = '/api/auth/restablecer-password';")
                .contains("JSON.stringify({token: token, nuevaPassword: nueva.value})")
                .contains("window.history.replaceState(null, '', window.location.pathname);")
                .contains("'Contraseña cambiada. Ya puedes iniciar sesión en la app'");
    }

    @Test
    @DisplayName("La página lleva las cuatro cabeceras de seguridad, cada una una sola vez y con su valor exacto")
    void lasCuatroCabeceras() throws Exception {
        HttpHeaders cabeceras = get(PAGINA + "?token=un.token.cualquiera").headers();

        assertThat(cabeceras.allValues("Referrer-Policy")).containsExactly("no-referrer");
        assertThat(cabeceras.allValues("Content-Security-Policy")).containsExactly(
                "default-src 'self'; script-src 'self'; style-src 'self'; font-src 'self'; "
                        + "form-action 'self'; frame-ancestors 'none'; base-uri 'none'");
        assertThat(cabeceras.allValues("Cache-Control")).containsExactly("no-store");
        assertThat(cabeceras.allValues("X-Content-Type-Options")).containsExactly("nosniff");
    }

    @Test
    @DisplayName("Solo esa página: ni su CSS, ni su JS, ni la API llevan su política ni su Referrer-Policy")
    void soloEsaPagina() throws Exception {
        HttpResponse<String> api = http.send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + puerto + "/api/auth/restablecer-password"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"token\":\"no.vale.nada\",\"nuevaPassword\":\"passw0rd123\"}"))
                .build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(api.statusCode()).isEqualTo(400);

        for (HttpResponse<String> otra : List.of(get(CSS), get(JS), get("/actuator/health"), api)) {
            assertThat(otra.headers().firstValue("Content-Security-Policy")).as(otra.uri().getPath()).isEmpty();
            assertThat(otra.headers().firstValue("Referrer-Policy")).as(otra.uri().getPath()).isEmpty();
        }
    }

    /*
     * Cubre los logs de la aplicación con los niveles del perfil de prueba. Los
     * DEBUG de DispatcherServlet y FilterChainProxy sí citarían la query, y que
     * producción no los tenga lo fija PerfilProdTest.sinQueryStringEnLosLogs.
     */
    @Test
    @DisplayName("El token de la dirección no llega a los logs de la aplicación")
    void elTokenNoLlegaAlLog(CapturedOutput salida) throws Exception {
        String token = "token-de-prueba-" + UUID.randomUUID();

        assertThat(get(PAGINA + "?token=" + token).statusCode()).isEqualTo(200);

        assertThat(salida.getAll()).doesNotContain(token);
    }

    @Test
    @DisplayName("El enlace que compone EmailService abre esta página: la ruta del correo y la del controller coinciden")
    void elEnlaceDelCorreoAbreLaPagina() throws Exception {
        EmailSender capturador = mock(EmailSender.class);
        new EmailService(capturador, "http://localhost:" + puerto, false)
                .enviarEnlaceRecuperacion("destinataria.de.prueba@example.com", "Ana", "un.token.cualquiera");

        ArgumentCaptor<CorreoSaliente> correo = ArgumentCaptor.forClass(CorreoSaliente.class);
        verify(capturador).enviar(correo.capture());
        Matcher enlace = Pattern.compile("http://localhost:" + puerto + "/\\S+").matcher(correo.getValue().texto());
        assertThat(enlace.find()).as("el correo lleva un enlace a este servidor").isTrue();

        HttpResponse<String> pagina = http.send(HttpRequest.newBuilder(URI.create(enlace.group())).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertThat(pagina.statusCode()).isEqualTo(200);
        assertThat(pagina.body()).contains("<form id=\"formulario\"");
    }

    /*
     * Pasó de verdad: los escapes de la expresión de «en blanco» acabaron en el
     * archivo como los caracteres que nombran, y U+2028 y U+2029 son fin de
     * línea para JavaScript. La expresión quedaba cortada, el navegador
     * rechazaba el script entero y la página se quedaba con el botón
     * desactivado, sin que ninguna prueba de aquí lo notara. Lo vio la prueba de
     * humo en Edge.
     */
    @Test
    @DisplayName("El script no lleva separadores de línea Unicode literales, y la expresión de «en blanco» va en ASCII")
    void sinSeparadoresDeLineaUnicode() throws Exception {
        String js = get(JS).body();

        assertThat(js).doesNotContain(String.valueOf((char) 0x2028)).doesNotContain(String.valueOf((char) 0x2029));
        String enBlanco = js.lines().filter(linea -> linea.contains("const EN_BLANCO")).findFirst().orElseThrow();
        assertThat(enBlanco.chars()).as("la expresión de «en blanco», en ASCII").allMatch(c -> c < 128);
    }

    @Test
    @DisplayName("El HTML solo se sirve por su ruta: no hay copia en la carpeta pública ni se llega a él por otra")
    void soloPorSuRuta() throws Exception {
        assertThat(get("/web/restablecer-password.html").statusCode()).isEqualTo(404);
        assertThat(get("/paginas/restablecer-password.html").statusCode()).isEqualTo(401);
    }

    private HttpResponse<String> get(String ruta) throws Exception {
        HttpRequest peticion = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + puerto + ruta))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        return http.send(peticion, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
