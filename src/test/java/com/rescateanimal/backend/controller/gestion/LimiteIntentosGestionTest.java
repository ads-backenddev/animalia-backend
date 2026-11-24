package com.rescateanimal.backend.controller.gestion;

import com.rescateanimal.backend.model.enums.EstadoProtectora;
import com.rescateanimal.backend.model.enums.Rol;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * El límite de intentos del login del panel (LimiteIntentosGestionFilter) y la
 * regla de los 72 bytes, con topes bajos para poder alcanzarlos.
 *
 * LO IMPORTANTE ES QUE EL CONTADOR SEA EL DE LA API: los intentos contra una
 * cuenta suman igual por la app que por el panel. Si las claves dejaran de
 * coincidir, quien prueba contraseñas tendría el doble de intentos.
 *
 * Cada prueba usa su propia dirección de origen, porque el contador por IP es
 * del contexto entero y no se reinicia entre pruebas.
 */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = {"app.auth.max-intentos-cuenta=3", "app.auth.max-intentos-ip=6"})
class LimiteIntentosGestionTest extends GestionPruebaBase {

    private static final String LOGIN = "/gestion/login";
    private static final String BLOQUEADO = LOGIN + "?error=DEMASIADOS_INTENTOS";
    private static final String INICIO = "/gestion/protectora/animales";

    private static RequestPostProcessor desde(String ip) {
        return peticion -> {
            peticion.setRemoteAddr(ip);
            return peticion;
        };
    }

    private void panel(String email, String password, String ip, String esperado) throws Exception {
        mvc.perform(post(LOGIN).with(csrf()).with(desde(ip)).param("email", email).param("password", password))
                .andExpect(redirectedUrl(esperado));
    }

    private int api(String email, String password, String ip) throws Exception {
        return mvc.perform(post("/api/auth/login").with(desde(ip)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("Tres fallos en el panel bloquean la cuenta en el panel y también en la API")
    void delPanelALaApi(CapturedOutput salida) throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);
        String email = emailDe("activa");
        for (int i = 0; i < 3; i++) {
            panel(email, "mala", "198.51.100.1", LOGIN + "?error=CREDENCIALES_INVALIDAS");
        }

        // Ya ni la buena: el intento no llega a comprobarse.
        panel(email, CLAVE, "198.51.100.1", BLOQUEADO);
        assertThat(api(email, CLAVE, "198.51.100.2")).isEqualTo(429);
        assertThat(salida.getOut()).contains("evento=LIMITE_INTENTOS resultado=BLOQUEADO_POR_CUENTA");
    }

    @Test
    @DisplayName("Tres fallos en la API bloquean la cuenta también en el panel, aunque cambie el formato del email")
    void deLaApiAlPanel() throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);
        String email = emailDe("activa");
        for (int i = 0; i < 3; i++) {
            assertThat(api(email, "mala", "198.51.100.3")).isEqualTo(401);
        }

        panel("  " + email.toUpperCase() + " ", CLAVE, "198.51.100.4", BLOQUEADO);
    }

    @Test
    @DisplayName("Un login correcto en el panel pone a cero el contador de la cuenta")
    void elExitoReinicia() throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);
        String email = emailDe("activa");

        panel(email, "mala", "198.51.100.5", LOGIN + "?error=CREDENCIALES_INVALIDAS");
        panel(email, "mala", "198.51.100.5", LOGIN + "?error=CREDENCIALES_INVALIDAS");
        panel(email, CLAVE, "198.51.100.5", INICIO);
        panel(email, "mala", "198.51.100.5", LOGIN + "?error=CREDENCIALES_INVALIDAS");
        panel(email, "mala", "198.51.100.5", LOGIN + "?error=CREDENCIALES_INVALIDAS");
        // Sin el reinicio serían cinco intentos, por encima de tres.
        panel(email, CLAVE, "198.51.100.5", INICIO);
    }

    @Test
    @DisplayName("Seis intentos desde una misma dirección, con cuentas distintas, la bloquean")
    void porDireccion(CapturedOutput salida) throws Exception {
        for (int i = 0; i < 6; i++) {
            panel(emailDe("nadie" + i), "mala", "198.51.100.6", LOGIN + "?error=CREDENCIALES_INVALIDAS");
        }
        panel(emailDe("otra"), "mala", "198.51.100.6", BLOQUEADO);
        assertThat(salida.getOut()).contains("evento=LIMITE_INTENTOS resultado=BLOQUEADO_POR_IP");
        // Otra dirección sigue pudiendo.
        panel(emailDe("otra"), "mala", "198.51.100.7", LOGIN + "?error=CREDENCIALES_INVALIDAS");
    }

    @Test
    @DisplayName("72 bytes: la contraseña exacta entra; con un byte más, aunque empiece por ella, no")
    void setentaYDosBytes() throws Exception {
        String clave72 = "a".repeat(71) + "Z";
        crearUsuario("admin72", Rol.ADMIN, passwordEncoder.encode(clave72));

        panel(emailDe("admin72"), clave72 + "x", "198.51.100.8", LOGIN + "?error=CREDENCIALES_INVALIDAS");
        panel(emailDe("admin72"), clave72, "198.51.100.8", "/gestion/admin/protectoras");
    }
}
