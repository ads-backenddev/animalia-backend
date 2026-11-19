package com.rescateanimal.backend.controller;

import com.jayway.jsonpath.JsonPath;
import com.rescateanimal.backend.repository.UsuarioRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * El límite de 72 bytes de BCrypt contra el servidor real: una contraseña nueva
 * que no cabe es un 400 PASSWORD_DEMASIADO_LARGA en el registro de ciudadano,
 * en el de protectora y al restablecer; y comprobar una que no cabe —el login,
 * la baja— es la misma respuesta que la de una contraseña equivocada. Nunca
 * un 500, que es lo que daba BCrypt antes.
 */
@ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "jwt.secret=secreto-solo-para-tests-de-al-menos-32-caracteres-1234567890")
class PasswordMaximoBytesTest {

    private static final String ENIE = String.valueOf((char) 0xF1);
    private static final String ASCII_72 = "a".repeat(72);
    private static final String ASCII_73 = "a".repeat(73);
    private static final String ENIES_36 = ENIE.repeat(36);
    private static final String ENIES_37 = ENIE.repeat(37);

    @LocalServerPort
    private int puerto;

    @Autowired
    private UsuarioRepository usuarioRepository;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<String> emails = new ArrayList<>();

    @AfterEach
    void limpiar() {
        emails.forEach(email -> usuarioRepository.findByEmail(email).ifPresent(usuarioRepository::delete));
    }

    @Test
    @DisplayName("Registro de ciudadano: 72 bytes ASCII y 36 eñes entran; 73 ASCII y 37 eñes, 400 PASSWORD_DEMASIADO_LARGA")
    void registroDeCiudadano() throws Exception {
        for (String larga : List.of(ASCII_73, ENIES_37)) {
            esDemasiadoLarga(registrar(nuevoEmail(), larga), "password");
        }
        for (String cabe : List.of(ASCII_72, ENIES_36)) {
            String email = nuevoEmail();
            assertThat(registrar(email, cabe).statusCode()).isEqualTo(201);
            assertThat(login(email, cabe).statusCode()).as("y se puede entrar con ella").isEqualTo(200);
        }
    }

    @Test
    @DisplayName("Registro de protectora: 73 bytes, 400 PASSWORD_DEMASIADO_LARGA")
    void registroDeProtectora() throws Exception {
        esDemasiadoLarga(post("/api/auth/registro/protectora", null, """
                {"nombre":"Ana","email":"%s","password":"%s","nombreOrganizacion":"Patitas",
                 "direccion":"Calle Mayor 1","zonaGeografica":"Madrid"}
                """.formatted(nuevoEmail(), ENIES_37)), "password");
    }

    @Test
    @DisplayName("Restablecer: 73 bytes, 400 PASSWORD_DEMASIADO_LARGA, antes incluso de mirar el token")
    void restablecer() throws Exception {
        esDemasiadoLarga(post("/api/auth/restablecer-password", null, """
                {"token":"no.vale.nada","nuevaPassword":"%s"}
                """.formatted(ASCII_73)), "nuevaPassword");
    }

    @Test
    @DisplayName("Login y baja con más de 72 bytes: 401 CREDENCIALES_INVALIDAS, como cualquier contraseña equivocada")
    void comprobarUnaQueNoCabe() throws Exception {
        String email = nuevoEmail();
        assertThat(registrar(email, ASCII_72).statusCode()).isEqualTo(201);

        for (String larga : List.of(ASCII_73, ENIES_37)) {
            esCredencialInvalida(login(email, larga));
            esCredencialInvalida(login(nuevoEmail(), larga));
        }

        String token = JsonPath.read(login(email, ASCII_72).body(), "$.token");
        esCredencialInvalida(enviar("DELETE", "/api/usuarios/me", token, """
                {"password":"%s"}
                """.formatted(ENIES_37)));
    }

    private static void esDemasiadoLarga(HttpResponse<String> respuesta, String campo) {
        assertThat(respuesta.statusCode()).as(respuesta.body()).isEqualTo(400);
        assertThat((String) JsonPath.read(respuesta.body(), "$.codigo")).isEqualTo("PASSWORD_DEMASIADO_LARGA");
        assertThat((String) JsonPath.read(respuesta.body(), "$.errores." + campo)).contains("72 bytes");
    }

    private static void esCredencialInvalida(HttpResponse<String> respuesta) {
        assertThat(respuesta.statusCode()).as("sin el cuerpo: si entra, lleva un token").isEqualTo(401);
        assertThat((String) JsonPath.read(respuesta.body(), "$.codigo")).isEqualTo("CREDENCIALES_INVALIDAS");
    }

    private String nuevoEmail() {
        String email = "bytes-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        emails.add(email);
        return email;
    }

    private HttpResponse<String> registrar(String email, String password) throws Exception {
        return post("/api/auth/registro/ciudadano", null, """
                {"nombre":"Ana","email":"%s","password":"%s"}
                """.formatted(email, password));
    }

    private HttpResponse<String> login(String email, String password) throws Exception {
        return post("/api/auth/login", null, """
                {"email":"%s","password":"%s"}
                """.formatted(email, password));
    }

    private HttpResponse<String> post(String ruta, String token, String cuerpo) throws Exception {
        return enviar("POST", ruta, token, cuerpo);
    }

    private HttpResponse<String> enviar(String metodo, String ruta, String token, String cuerpo) throws Exception {
        HttpRequest.Builder peticion = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + puerto + ruta))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .method(metodo, HttpRequest.BodyPublishers.ofString(cuerpo, StandardCharsets.UTF_8));
        if (token != null) {
            peticion.header("Authorization", "Bearer " + token);
        }
        return http.send(peticion.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
}
