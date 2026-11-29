package com.rescateanimal.backend.controller.gestion;

import com.jayway.jsonpath.JsonPath;
import com.rescateanimal.backend.dto.request.CrearMatchRequest;
import com.rescateanimal.backend.model.Protectora;
import com.rescateanimal.backend.model.Usuario;
import com.rescateanimal.backend.model.enums.EstadoProtectora;
import com.rescateanimal.backend.model.enums.Rol;
import com.rescateanimal.backend.model.enums.TipoPublicacion;
import com.rescateanimal.backend.service.MatchService;
import com.rescateanimal.backend.service.MensajeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Las dos cadenas de seguridad contra el servidor real, con cookies y cabeceras
 * de verdad, que MockMvc no aplica igual:
 *
 * - La cookie del panel no abre la API, y el token de la API no abre el panel.
 * - La cookie sale con sus atributos (los pone Tomcat, no Spring Security).
 * - Un mensaje escrito en el panel llega al topic STOMP del chat, que es por
 *   donde lo recibe la app en tiempo real.
 */
class GestionCadenasTest extends GestionPruebaBase {

    private static final Duration ESPERA = Duration.ofSeconds(10);
    private static final Pattern CSRF = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    @LocalServerPort
    private int puerto;
    @Autowired
    private MatchService matchService;

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private WebSocketStompClient stompClient;
    private StompSession stomp;

    @AfterEach
    void cerrarStomp() {
        if (stomp != null && stomp.isConnected()) {
            stomp.disconnect();
        }
        if (stompClient != null) {
            stompClient.stop();
        }
    }

    // ------------------------------------------------------------- Apoyo

    private URI uri(String ruta) {
        return URI.create("http://localhost:" + puerto + ruta);
    }

    private static String cookieDe(HttpResponse<?> respuesta) {
        return respuesta.headers().allValues("Set-Cookie").stream()
                .filter(c -> c.startsWith("RA_GESTION="))
                .map(c -> c.substring(0, c.indexOf(';')))
                .findFirst().orElse(null);
    }

    /** Entra en el panel como lo haría un navegador y devuelve la cookie "RA_GESTION=...". */
    private String entrarEnElPanel(String email, List<String> setCookies) throws Exception {
        HttpResponse<String> pagina = http.send(HttpRequest.newBuilder(uri("/gestion/login")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        String cookie = cookieDe(pagina);
        Matcher token = CSRF.matcher(pagina.body());
        assertThat(token.find()).as("la página de login lleva el token CSRF").isTrue();

        String formulario = "email=" + URLEncoder.encode(email, StandardCharsets.UTF_8)
                + "&password=" + URLEncoder.encode(CLAVE, StandardCharsets.UTF_8)
                + "&_csrf=" + URLEncoder.encode(token.group(1), StandardCharsets.UTF_8);
        HttpResponse<String> login = http.send(HttpRequest.newBuilder(uri("/gestion/login"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .header("Cookie", cookie)
                        .POST(HttpRequest.BodyPublishers.ofString(formulario)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(302);
        setCookies.addAll(login.headers().allValues("Set-Cookie"));
        String nueva = cookieDe(login);
        return nueva != null ? nueva : cookie;
    }

    private String tokenDeLaApi(String email) throws Exception {
        HttpResponse<String> login = http.send(HttpRequest.newBuilder(uri("/api/auth/login"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(
                                "{\"email\":\"" + email + "\",\"password\":\"" + CLAVE + "\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        return JsonPath.read(login.body(), "$.token");
    }

    private HttpResponse<String> get(String ruta, String cabecera, String valor) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(ruta)).header(cabecera, valor).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    // ----------------------------------------------------------- Pruebas

    @Test
    @DisplayName("Con sesión, una ruta inexistente o un GET a una acción POST dan la página de error del panel, no un 401")
    void erroresFueraDeUnControllerConPaginaDelPanel() throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);
        String cookie = entrarEnElPanel(emailDe("activa"), new java.util.ArrayList<>());

        HttpResponse<String> noExiste = http.send(HttpRequest.newBuilder(uri("/gestion/protectora/no-existe"))
                .header("Cookie", cookie).header("Accept", "text/html").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(noExiste.statusCode()).isEqualTo(404);
        assertThat(noExiste.body()).contains("No encontrado").contains("Cerrar sesión");
        assertThat(noExiste.headers().firstValue("Content-Security-Policy").orElse("")).contains("default-src 'self'");

        HttpResponse<String> soloPost = http.send(HttpRequest.newBuilder(uri("/gestion/protectora/animales/1/retirar"))
                .header("Cookie", cookie).header("Accept", "text/html").GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(soloPost.statusCode()).isEqualTo(405);
        assertThat(soloPost.body()).contains("gestion.css");
    }

    @Test
    @DisplayName("Una foto de más de 5 MB en el alta da una página que lo dice, no un acceso denegado ni JSON")
    void fotoDemasiadoGrande() throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);
        String cookie = entrarEnElPanel(emailDe("activa"), new java.util.ArrayList<>());
        HttpResponse<String> formulario = get("/gestion/protectora/animales/nuevo", "Cookie", cookie);
        Matcher token = CSRF.matcher(formulario.body());
        assertThat(token.find()).isTrue();

        String limite = "----humo" + sufijo;
        java.io.ByteArrayOutputStream cuerpo = new java.io.ByteArrayOutputStream();
        String[][] campos = {{"_csrf", token.group(1)}, {"nombre", "Grande"}, {"especie", "Perro"},
                {"tamanyo", "MEDIANO"}, {"descripcion", "x"}, {"zonaGeografica", "Valencia"}};
        for (String[] campo : campos) {
            cuerpo.write(("--" + limite + "\r\nContent-Disposition: form-data; name=\"" + campo[0] + "\"\r\n\r\n"
                    + campo[1] + "\r\n").getBytes(StandardCharsets.UTF_8));
        }
        cuerpo.write(("--" + limite + "\r\nContent-Disposition: form-data; name=\"foto\"; filename=\"grande.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        cuerpo.write(new byte[6 * 1024 * 1024]);
        cuerpo.write(("\r\n--" + limite + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpResponse<String> alta = http.send(HttpRequest.newBuilder(uri("/gestion/protectora/animales"))
                        .header("Cookie", cookie).header("Accept", "text/html")
                        .header("Content-Type", "multipart/form-data; boundary=" + limite)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(cuerpo.toByteArray())).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(alta.statusCode()).isEqualTo(413);
        assertThat(alta.body()).contains("5 MB").contains("gestion.css").doesNotContain("\"codigo\"");
    }

    @Test
    @DisplayName("La cookie del panel sale HttpOnly, SameSite=Lax y con ruta /gestion, y cambia al entrar")
    void atributosDeLaCookie() throws Exception {
        crearUsuario("admin", Rol.ADMIN);
        HttpResponse<String> pagina = http.send(HttpRequest.newBuilder(uri("/gestion/login")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        String antes = cookieDe(pagina);
        List<String> setCookies = new java.util.ArrayList<>();
        String despues = entrarEnElPanel(emailDe("admin"), setCookies);

        assertThat(despues).isNotEqualTo(antes);
        String cabecera = setCookies.stream().filter(c -> c.startsWith("RA_GESTION=")).findFirst().orElseThrow();
        assertThat(cabecera).contains("Path=/gestion").contains("HttpOnly").containsIgnoringCase("SameSite=Lax")
                // En local va por http; en prod lleva Secure (PerfilProdTest).
                .doesNotContain("Secure");
    }

    @Test
    @DisplayName("La API no acepta la cookie del panel: sigue exigiendo el token")
    void laApiNoAceptaLaCookie() throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);
        String cookie = entrarEnElPanel(emailDe("activa"), new java.util.ArrayList<>());

        // Con la cookie, el panel abre...
        assertThat(get("/gestion/protectora/interesados", "Cookie", cookie).statusCode()).isEqualTo(200);
        // ...y la API, no.
        assertThat(get("/api/protectoras/panel/animales", "Cookie", cookie).statusCode()).isEqualTo(401);
        assertThat(get("/api/matches/limite", "Cookie", cookie).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("El panel no acepta el token de la API: sin sesión, al login, y su JSON responde 401")
    void elPanelNoAceptaElToken() throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);
        String token = tokenDeLaApi(emailDe("activa"));

        // Con el token, la API abre...
        assertThat(get("/api/protectoras/panel/animales", "Authorization", "Bearer " + token).statusCode())
                .isEqualTo(200);
        // ...y el panel, no.
        HttpResponse<String> pagina = get("/gestion/protectora/animales", "Authorization", "Bearer " + token);
        assertThat(pagina.statusCode()).isEqualTo(302);
        assertThat(pagina.headers().firstValue("Location").orElseThrow()).endsWith("/gestion/login");
        assertThat(get("/gestion/api/chats/1/mensajes", "Authorization", "Bearer " + token).statusCode())
                .isEqualTo(401);
    }

    @Test
    @DisplayName("Un mensaje enviado desde el panel llega al topic STOMP del chat, donde lo recibe la app")
    void mensajeDelPanelAlTopic() throws Exception {
        Protectora protectora = crearProtectora("activa", EstadoProtectora.ACTIVA);
        Usuario ciudadano = crearUsuario("ciudadano", Rol.CIUDADANO);
        Long chatId = matchService.deslizar(new CrearMatchRequest(
                animalDe(protectora, "Luna").getId(), TipoPublicacion.ADOPCION, true), ciudadano.getId()).getChatId();

        BlockingQueue<String> recibidos = suscribirse(tokenDeLaApi(emailDe("ciudadano")), chatId);

        String cookie = entrarEnElPanel(emailDe("activa"), new java.util.ArrayList<>());
        HttpResponse<String> chat = get("/gestion/protectora/chats/" + chatId, "Cookie", cookie);
        Matcher token = Pattern.compile("name=\"csrf-token\" content=\"([^\"]+)\"").matcher(chat.body());
        assertThat(token.find()).isTrue();

        HttpResponse<String> envio = http.send(HttpRequest.newBuilder(uri("/gestion/api/chats/" + chatId + "/mensajes"))
                        .header("Cookie", cookie)
                        .header("X-CSRF-TOKEN", token.group(1))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"contenido\":\"Hola desde el panel\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(envio.statusCode()).isEqualTo(201);

        String llegado = recibidos.poll(ESPERA.toSeconds(), TimeUnit.SECONDS);
        assertThat(llegado).as("el mensaje tiene que llegar por " + MensajeService.CANAL_CHAT + chatId).isNotNull();
        assertThat((String) JsonPath.read(llegado, "$.contenido")).isEqualTo("Hola desde el panel");
        assertThat(((Number) JsonPath.read(llegado, "$.emisor.id")).longValue())
                .isEqualTo(protectora.getUsuario().getId());
    }

    private BlockingQueue<String> suscribirse(String token, Long chatId) throws Exception {
        ThreadPoolTaskScheduler planificador = new ThreadPoolTaskScheduler();
        planificador.setPoolSize(1);
        planificador.setThreadNamePrefix("stomp-gestion-");
        planificador.initialize();

        stompClient = new WebSocketStompClient(new StandardWebSocketClient());
        stompClient.setMessageConverter(new SimpleMessageConverter());
        stompClient.setTaskScheduler(planificador);
        stomp = stompClient.connectAsync("ws://localhost:" + puerto + "/ws?token=" + token,
                new StompSessionHandlerAdapter() {}).get(ESPERA.toSeconds(), TimeUnit.SECONDS);

        BlockingQueue<String> recibidos = new LinkedBlockingQueue<>();
        stomp.subscribe(MensajeService.CANAL_CHAT + chatId, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                recibidos.add(new String((byte[]) payload, StandardCharsets.UTF_8));
            }
        });
        // La suscripción es asíncrona: un instante para que el servidor la registre.
        Thread.sleep(500);
        return recibidos;
    }
}
