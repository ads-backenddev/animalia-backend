package com.rescateanimal.backend.controller.gestion;

import com.rescateanimal.backend.model.Protectora;
import com.rescateanimal.backend.model.Usuario;
import com.rescateanimal.backend.model.enums.EstadoProtectora;
import com.rescateanimal.backend.model.enums.Rol;
import com.rescateanimal.backend.security.VigenciaSesionGestionFilter;
import com.rescateanimal.backend.service.AdminService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpSession;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Seguridad del panel web de gestión (GestionSecurityConfig): quién entra, con
 * qué sesión, y cuándo se le echa.
 */
@ExtendWith(OutputCaptureExtension.class)
class GestionSeguridadTest extends GestionPruebaBase {

    private static final String LOGIN = "/gestion/login";
    private static final String INICIO_PROTECTORA = "/gestion/protectora/animales";
    private static final String INICIO_ADMIN = "/gestion/admin/protectoras";

    @Autowired
    private AdminService adminService;
    @Autowired
    private ServerProperties serverProperties;

    // --------------------------------------------------------------- Entrada

    @Test
    @DisplayName("Sin sesión, las páginas del panel mandan al login y su API JSON responde 401")
    void sinSesion() throws Exception {
        mvc.perform(get("/gestion")).andExpect(redirectedUrl(LOGIN));
        mvc.perform(get(INICIO_PROTECTORA)).andExpect(redirectedUrl(LOGIN));
        mvc.perform(get(INICIO_ADMIN)).andExpect(redirectedUrl(LOGIN));
        mvc.perform(get("/gestion/api/chats/1/mensajes")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("La página de login se sirve sin sesión, con el formulario y su token CSRF")
    void paginaDeLogin() throws Exception {
        mvc.perform(get(LOGIN))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("name=\"_csrf\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("name=\"email\"")))
                // Con icono propio el navegador no pide /favicon.ico, que es de la API (401).
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "<link rel=\"icon\" type=\"image/svg+xml\" href=\"/gestion/recursos/icono.svg\">")));
        mvc.perform(get("/gestion/recursos/icono.svg"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("image/svg+xml")));
    }

    @Test
    @DisplayName("Una protectora ACTIVA y un administrador entran, cada uno a su inicio, y queda en la auditoría")
    void entranLosQueTienenPanel(CapturedOutput salida) throws Exception {
        Protectora protectora = crearProtectora("activa", EstadoProtectora.ACTIVA);
        Usuario admin = crearUsuario("admin", Rol.ADMIN);

        entrar(emailDe("activa"), INICIO_PROTECTORA);
        entrar(emailDe("admin"), INICIO_ADMIN);

        assertThat(salida.getOut())
                .contains("evento=LOGIN_PANEL resultado=OK usuario=" + protectora.getUsuario().getId())
                .contains("evento=LOGIN_PANEL resultado=OK usuario=" + admin.getId());
    }

    @Test
    @DisplayName("Un ciudadano con la contraseña buena no entra: error de acceso y ninguna sesión")
    void ciudadanoNoEntra(CapturedOutput salida) throws Exception {
        Usuario ciudadano = crearUsuario("ciudadano", Rol.CIUDADANO);
        MockHttpSession sesion = new MockHttpSession();

        mvc.perform(post(LOGIN).session(sesion).with(csrf())
                        .param("email", emailDe("ciudadano")).param("password", CLAVE))
                .andExpect(redirectedUrl(LOGIN + "?error=SIN_ACCESO_AL_PANEL"));

        mvc.perform(get("/gestion").session(sesion)).andExpect(redirectedUrl(LOGIN));
        mvc.perform(get(LOGIN + "?error=SIN_ACCESO_AL_PANEL"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        "solo para protectoras y administradores")));
        assertThat(salida.getOut())
                .contains("evento=LOGIN_PANEL resultado=SIN_ACCESO_AL_PANEL usuario=" + ciudadano.getId());
    }

    @Test
    @DisplayName("Una protectora pendiente o rechazada no entra, con el mismo código que la API")
    void protectoraSinVerificarNoEntra() throws Exception {
        crearProtectora("pendiente", EstadoProtectora.PENDIENTE);
        crearProtectora("rechazada", EstadoProtectora.RECHAZADA);

        mvc.perform(post(LOGIN).with(csrf()).param("email", emailDe("pendiente")).param("password", CLAVE))
                .andExpect(redirectedUrl(LOGIN + "?error=PROTECTORA_PENDIENTE"));
        mvc.perform(post(LOGIN).with(csrf()).param("email", emailDe("rechazada")).param("password", CLAVE))
                .andExpect(redirectedUrl(LOGIN + "?error=PROTECTORA_RECHAZADA"));
    }

    @Test
    @DisplayName("Contraseña equivocada o email inexistente: el mismo mensaje")
    void credencialesInvalidas() throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);

        mvc.perform(post(LOGIN).with(csrf()).param("email", emailDe("activa")).param("password", "otra-clave"))
                .andExpect(redirectedUrl(LOGIN + "?error=CREDENCIALES_INVALIDAS"));
        mvc.perform(post(LOGIN).with(csrf()).param("email", emailDe("nadie")).param("password", CLAVE))
                .andExpect(redirectedUrl(LOGIN + "?error=CREDENCIALES_INVALIDAS"));
    }

    @Test
    @DisplayName("El código de error de la URL no se pinta: uno desconocido da el mensaje genérico")
    void codigoDesconocido() throws Exception {
        mvc.perform(get(LOGIN + "?error=<script>alert(1)</script>"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("alert(1)"))))
                .andExpect(content().string(org.hamcrest.Matchers.containsString(
                        GestionAccesoController.MENSAJE_GENERICO)));
    }

    // ----------------------------------------------------------------- Roles

    @Test
    @DisplayName("Una protectora no entra en la parte de administrador, ni un administrador en la de protectora")
    void cadaRolEnLoSuyo() throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);
        crearUsuario("admin", Rol.ADMIN);
        MockHttpSession protectora = entrar(emailDe("activa"), INICIO_PROTECTORA);
        MockHttpSession admin = entrar(emailDe("admin"), INICIO_ADMIN);

        mvc.perform(get(INICIO_ADMIN).session(protectora))
                .andExpect(status().isForbidden())
                .andExpect(forwardedUrl("/gestion/acceso-denegado"));
        mvc.perform(get("/gestion/admin/usuarios").session(protectora)).andExpect(status().isForbidden());
        mvc.perform(get(INICIO_PROTECTORA).session(admin)).andExpect(status().isForbidden());
        mvc.perform(get("/gestion/api/chats/1/mensajes").session(admin)).andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------ CSRF y sesión

    @Test
    @DisplayName("Sin token CSRF se rechaza el login, el logout y cualquier POST")
    void sinCsrf() throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);

        mvc.perform(post(LOGIN).param("email", emailDe("activa")).param("password", CLAVE))
                .andExpect(status().isForbidden());

        MockHttpSession sesion = entrar(emailDe("activa"), INICIO_PROTECTORA);
        mvc.perform(post("/gestion/logout").session(sesion)).andExpect(status().isForbidden());
        mvc.perform(post("/gestion/logout").session(sesion).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        // La sesión sigue abierta: el logout sin token no ha hecho nada.
        mvc.perform(get("/gestion").session(sesion)).andExpect(redirectedUrl(INICIO_PROTECTORA));
    }

    @Test
    @DisplayName("Al entrar cambia el identificador de sesión")
    void nuevoIdentificador() throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);
        MockHttpSession sesion = new MockHttpSession();
        mvc.perform(get(LOGIN).session(sesion)).andExpect(status().isOk());
        String antes = sesion.getId();

        mvc.perform(post(LOGIN).session(sesion).with(csrf())
                        .param("email", emailDe("activa")).param("password", CLAVE))
                .andExpect(redirectedUrl(INICIO_PROTECTORA));

        assertThat(sesion.getId()).isNotEqualTo(antes);
    }

    @Test
    @DisplayName("El logout por POST invalida la sesión, borra la cookie y queda en la auditoría")
    void logout(CapturedOutput salida) throws Exception {
        Protectora protectora = crearProtectora("activa", EstadoProtectora.ACTIVA);
        MockHttpSession sesion = entrar(emailDe("activa"), INICIO_PROTECTORA);

        mvc.perform(post("/gestion/logout").session(sesion).with(csrf()))
                .andExpect(redirectedUrl(LOGIN + "?salida"))
                .andExpect(header().stringValues("Set-Cookie",
                        org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.startsWith("RA_GESTION=;"))));

        assertThat(sesion.isInvalid()).isTrue();
        assertThat(salida.getOut())
                .contains("evento=LOGOUT_PANEL resultado=OK usuario=" + protectora.getUsuario().getId());
    }

    @Test
    @DisplayName("La sesión caduca a los 30 minutos de inactividad")
    void caducidad() {
        assertThat(serverProperties.getServlet().getSession().getTimeout()).isEqualTo(Duration.ofMinutes(30));
        assertThat(serverProperties.getServlet().getSession().getCookie().getHttpOnly()).isTrue();
        assertThat(serverProperties.getServlet().getSession().getCookie().getPath()).isEqualTo("/gestion");
    }

    // -------------------------------------------------------------- Expulsión

    @Test
    @DisplayName("Si el administrador bloquea la cuenta con la sesión abierta, la siguiente petición la expulsa")
    void bloqueoExpulsa(CapturedOutput salida) throws Exception {
        Protectora protectora = crearProtectora("activa", EstadoProtectora.ACTIVA);
        Usuario admin = crearUsuario("admin", Rol.ADMIN);
        MockHttpSession sesion = entrar(emailDe("activa"), INICIO_PROTECTORA);
        mvc.perform(get("/gestion").session(sesion)).andExpect(redirectedUrl(INICIO_PROTECTORA));

        adminService.bloquear(protectora.getUsuario().getId(), "Pruebas", admin.getId());

        mvc.perform(get("/gestion").session(sesion))
                .andExpect(redirectedUrl(LOGIN + "?error=CUENTA_BLOQUEADA"));
        assertThat(sesion.isInvalid()).isTrue();
        assertThat(salida.getOut()).contains(
                "evento=EXPULSION_PANEL resultado=CUENTA_BLOQUEADA usuario=" + protectora.getUsuario().getId());
    }

    @Test
    @DisplayName("Si el administrador rechaza la protectora con la sesión abierta, también la expulsa; en la API JSON, 401")
    void rechazoExpulsa() throws Exception {
        Protectora protectora = crearProtectora("activa", EstadoProtectora.ACTIVA);
        Usuario admin = crearUsuario("admin", Rol.ADMIN);
        MockHttpSession sesion = entrar(emailDe("activa"), INICIO_PROTECTORA);

        adminService.rechazarProtectora(protectora.getId(), "Pruebas", admin.getId());

        mvc.perform(get("/gestion/api/chats/1/mensajes").session(sesion))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("PROTECTORA_RECHAZADA")));
        assertThat(sesion.isInvalid()).isTrue();
    }

    @Test
    @DisplayName("Un cambio de contraseña posterior al login cierra la sesión")
    void cambioDeContrasenaExpulsa() throws Exception {
        Protectora protectora = crearProtectora("activa", EstadoProtectora.ACTIVA);
        MockHttpSession sesion = entrar(emailDe("activa"), INICIO_PROTECTORA);

        Usuario cuenta = usuarioRepository.findById(protectora.getUsuario().getId()).orElseThrow();
        cuenta.setPasswordChangedAt(Instant.now().plusSeconds(5));
        usuarioRepository.save(cuenta);

        mvc.perform(get("/gestion").session(sesion))
                .andExpect(redirectedUrl(LOGIN + "?error=PASSWORD_CAMBIADA"));
    }

    @Test
    @DisplayName("Treinta minutos sin actividad de la persona cierran la sesión, aunque haya consultas automáticas")
    void inactividadExpulsa(CapturedOutput salida) throws Exception {
        crearUsuario("admin", Rol.ADMIN);
        MockHttpSession sesion = entrar(emailDe("admin"), INICIO_ADMIN);

        // Hace 29 minutos: una consulta automática no la renueva...
        Instant hace29 = Instant.now().minus(Duration.ofMinutes(29));
        sesion.setAttribute(VigenciaSesionGestionFilter.ULTIMA_ACTIVIDAD, hace29);
        mvc.perform(get("/gestion").session(sesion).header(VigenciaSesionGestionFilter.CABECERA_AUTOMATICA, "1"))
                .andExpect(redirectedUrl(INICIO_ADMIN));
        assertThat(sesion.getAttribute(VigenciaSesionGestionFilter.ULTIMA_ACTIVIDAD)).isEqualTo(hace29);

        // ...y una petición de la persona, sí.
        mvc.perform(get("/gestion").session(sesion)).andExpect(redirectedUrl(INICIO_ADMIN));
        assertThat((Instant) sesion.getAttribute(VigenciaSesionGestionFilter.ULTIMA_ACTIVIDAD)).isAfter(hace29);

        // Los recursos estáticos que pide el navegador al pintar una página tampoco cuentan.
        sesion.setAttribute(VigenciaSesionGestionFilter.ULTIMA_ACTIVIDAD, hace29);
        mvc.perform(get("/gestion/recursos/gestion.css").session(sesion)).andExpect(status().isOk());
        assertThat(sesion.getAttribute(VigenciaSesionGestionFilter.ULTIMA_ACTIVIDAD)).isEqualTo(hace29);

        // Hace 31 minutos: fuera.
        sesion.setAttribute(VigenciaSesionGestionFilter.ULTIMA_ACTIVIDAD, Instant.now().minus(Duration.ofMinutes(31)));
        mvc.perform(get("/gestion").session(sesion))
                .andExpect(redirectedUrl(LOGIN + "?error=INACTIVIDAD"));
        assertThat(salida.getOut()).contains("evento=EXPULSION_PANEL resultado=INACTIVIDAD");
    }

    // -------------------------------------------------------------- Cabeceras

    @Test
    @DisplayName("Las páginas del panel, con y sin sesión, llevan CSP, Referrer-Policy, nosniff y no-store")
    void cabeceras() throws Exception {
        crearUsuario("admin", Rol.ADMIN);
        MockHttpSession sesion = entrar(emailDe("admin"), INICIO_ADMIN);

        for (var peticion : new org.springframework.test.web.servlet.RequestBuilder[]{
                get(LOGIN), get("/gestion/admin/protectoras/inexistente").session(sesion),
                get("/gestion").session(sesion)}) {
            mvc.perform(peticion)
                    .andExpect(header().string("Content-Security-Policy",
                            org.springframework.test.util.ReflectionTestUtils.getField(
                                    com.rescateanimal.backend.config.GestionSecurityConfig.class,
                                    "POLITICA_DE_CONTENIDO").toString()))
                    .andExpect(header().string("Content-Security-Policy",
                            org.hamcrest.Matchers.allOf(
                                    org.hamcrest.Matchers.containsString("default-src 'self'"),
                                    org.hamcrest.Matchers.containsString("frame-ancestors 'none'"),
                                    org.hamcrest.Matchers.containsString("form-action 'self'"),
                                    org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("unsafe")))))
                    .andExpect(header().string("Referrer-Policy", "no-referrer"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")));
        }
    }
}
