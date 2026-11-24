package com.rescateanimal.backend.controller.gestion;

import com.rescateanimal.backend.model.Protectora;
import com.rescateanimal.backend.model.Usuario;
import com.rescateanimal.backend.model.enums.EstadoProtectora;
import com.rescateanimal.backend.model.enums.Rol;
import com.rescateanimal.backend.repository.NotificacionRepository;
import com.rescateanimal.backend.repository.ProtectoraRepository;
import com.rescateanimal.backend.repository.UsuarioRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;

/**
 * Lo común a las pruebas del panel web de gestión: el contexto completo contra
 * PostgreSQL (perfil test, base levantada), MockMvc con TODOS los filtros —las
 * dos cadenas de seguridad incluidas— y las cuentas de prueba, que se borran al
 * terminar.
 *
 * Las anotaciones son las mismas en todas las subclases para que compartan un
 * solo contexto de Spring.
 */
@ActiveProfiles("test")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "jwt.secret=secreto-solo-para-tests-de-al-menos-32-caracteres-1234567890")
@AutoConfigureMockMvc
abstract class GestionPruebaBase {

    static final String CLAVE = "passw0rd123";

    /** El hash de CLAVE, calculado una vez: BCrypt de coste 12 cuesta un cuarto de segundo. */
    private static String hashClave;

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected UsuarioRepository usuarioRepository;
    @Autowired
    protected ProtectoraRepository protectoraRepository;
    @Autowired
    protected NotificacionRepository notificacionRepository;
    @Autowired
    protected PasswordEncoder passwordEncoder;

    protected String sufijo;
    protected final List<Long> usuariosCreados = new ArrayList<>();
    protected final List<Long> protectorasCreadas = new ArrayList<>();

    @BeforeEach
    void prepararBase() {
        sufijo = UUID.randomUUID().toString().substring(0, 8);
        if (hashClave == null) {
            hashClave = passwordEncoder.encode(CLAVE);
        }
    }

    /** Lo que borran las subclases antes que las cuentas (animales, fotos, chats...). */
    protected void limpiarDatos() {
    }

    @AfterEach
    void limpiarBase() {
        limpiarDatos();
        notificacionRepository.deleteAll(notificacionRepository.findAll().stream()
                .filter(n -> usuariosCreados.contains(n.getUsuario().getId()))
                .toList());
        protectoraRepository.deleteAllById(protectorasCreadas);
        usuarioRepository.deleteAllById(usuariosCreados);
    }

    protected String emailDe(String quien) {
        return quien + "-" + sufijo + "@gestion.test";
    }

    protected Usuario crearUsuario(String quien, Rol rol) {
        return crearUsuario(quien, rol, hashClave);
    }

    protected Usuario crearUsuario(String quien, Rol rol, String hash) {
        Usuario usuario = new Usuario();
        usuario.setNombre("Prueba " + quien);
        usuario.setEmail(emailDe(quien));
        usuario.setPasswordHash(hash);
        usuario.setRol(rol);
        usuario.setIdioma("es");
        usuario.setActivo(true);
        Usuario guardado = usuarioRepository.save(usuario);
        usuariosCreados.add(guardado.getId());
        return guardado;
    }

    /** Una protectora con su cuenta, en el estado pedido. */
    protected Protectora crearProtectora(String quien, EstadoProtectora estado) {
        Usuario cuenta = crearUsuario(quien, Rol.PROTECTORA);
        Protectora protectora = new Protectora();
        protectora.setUsuario(cuenta);
        protectora.setNombreOrganizacion("Protectora " + quien + " " + sufijo);
        protectora.setDireccion("Calle de prueba 1");
        protectora.setZonaGeografica("Valencia");
        protectora.setEstado(estado);
        protectora.setEsPersonaFisica(false);
        Protectora guardada = protectoraRepository.save(protectora);
        protectorasCreadas.add(guardada.getId());
        return guardada;
    }

    /** Entra en el panel por el formulario y devuelve la sesión abierta. */
    protected MockHttpSession entrar(String email, String inicioEsperado) throws Exception {
        MockHttpSession sesion = new MockHttpSession();
        mvc.perform(post("/gestion/login").session(sesion).with(csrf())
                        .param("email", email).param("password", CLAVE))
                .andExpect(redirectedUrl(inicioEsperado));
        return sesion;
    }
}
