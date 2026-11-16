package com.rescateanimal.backend.controller;

import com.rescateanimal.backend.dto.request.RestablecerPasswordRequest;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La página del enlace del correo de recuperación (GET /restablecer-password)
 * contra el servidor real: se sirve sin autenticar, con su CSS y su JS, sin nada
 * externo, y con las mismas reglas de contraseña que el DTO del endpoint.
 *
 * Lo que hace el script en el navegador no se puede ejecutar aquí —el proyecto
 * no tiene motor de JavaScript—; lo que sí se fija es lo que tiene que decir
 * para cumplir el contrato: a qué endpoint llama, con qué campos y qué límites.
 */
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
    }

    @Test
    @DisplayName("El formulario y el script piden lo mismo que RestablecerPasswordRequest, y lo mandan a su endpoint")
    void mismasReglasQueElDto() throws Exception {
        var campo = RestablecerPasswordRequest.class.getDeclaredField("nuevaPassword");
        Size tamanyo = campo.getAnnotation(Size.class);
        assertThat(campo.getAnnotation(NotBlank.class)).isNotNull();
        assertThat(RestablecerPasswordRequest.class.getDeclaredField("token")).isNotNull();

        String limites = "required minlength=\"" + tamanyo.min() + "\" maxlength=\"" + tamanyo.max() + "\"";
        String html = get(PAGINA).body();
        assertThat(html.split(limites, -1)).as("los dos campos con los límites del DTO").hasSize(3);

        assertThat(get(JS).body())
                .contains("const MINIMO = " + tamanyo.min() + ";")
                .contains("const MAXIMO = " + tamanyo.max() + ";")
                .contains("const ENDPOINT = '/api/auth/restablecer-password';")
                .contains("JSON.stringify({token: token, nuevaPassword: nueva.value})")
                .contains("window.history.replaceState(null, '', window.location.pathname);")
                .contains("'Contraseña cambiada. Ya puedes iniciar sesión en la app'");
    }

    @Test
    @DisplayName("El HTML solo se sirve por su ruta: no hay copia en la carpeta pública ni se llega a él por otra")
    void soloPorSuRuta() throws Exception {
        assertThat(get("/web/restablecer-password.html").statusCode()).isEqualTo(404);
        assertThat(get("/paginas/restablecer-password.html").statusCode()).isEqualTo(401);
        assertThat(get("/web/../paginas/restablecer-password.html").statusCode()).isNotEqualTo(200);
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
