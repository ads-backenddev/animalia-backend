package com.rescateanimal.backend.dto.validacion;

import com.rescateanimal.backend.config.SecurityConfig;
import com.rescateanimal.backend.dto.request.RegistroCiudadanoRequest;
import com.rescateanimal.backend.dto.request.RegistroProtectoraRequest;
import com.rescateanimal.backend.dto.request.RestablecerPasswordRequest;
import com.rescateanimal.backend.exception.PasswordDemasiadoLargaException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * El límite de 72 bytes de BCrypt en las contraseñas nuevas: el validador, los
 * tres DTO que lo llevan y la red del codificador. La eñe ocupa dos bytes en
 * UTF-8, así que 36 caben (72 bytes) y 37 no (74).
 */
class MaximoBytesPasswordTest {

    private static final String ENIE = String.valueOf((char) 0xF1);
    private static final String ASCII_72 = "a".repeat(72);
    private static final String ASCII_73 = "a".repeat(73);
    private static final String ENIES_36 = ENIE.repeat(36);
    private static final String ENIES_37 = ENIE.repeat(37);

    private static ValidatorFactory fabrica;
    private static Validator validador;

    @BeforeAll
    static void preparar() {
        fabrica = Validation.buildDefaultValidatorFactory();
        validador = fabrica.getValidator();
    }

    @AfterAll
    static void cerrar() {
        fabrica.close();
    }

    @Test
    @DisplayName("Se cuentan bytes en UTF-8: 72 y 73 ASCII, 36 y 37 eñes")
    void cuentaBytes() {
        assertThat(ENIES_36.getBytes(StandardCharsets.UTF_8)).hasSize(72);
        assertThat(ENIES_37.getBytes(StandardCharsets.UTF_8)).hasSize(74);

        assertThat(MaximoBytesPasswordValidator.cabe(ASCII_72)).isTrue();
        assertThat(MaximoBytesPasswordValidator.cabe(ASCII_73)).isFalse();
        assertThat(MaximoBytesPasswordValidator.cabe(ENIES_36)).isTrue();
        assertThat(MaximoBytesPasswordValidator.cabe(ENIES_37)).isFalse();
    }

    @Test
    @DisplayName("Los tres DTO con contraseña nueva aceptan 72 bytes y rechazan 73 con @MaximoBytesPassword")
    void losTresDto() {
        for (String larga : new String[]{ASCII_73, ENIES_37}) {
            assertThat(codigos(new RegistroCiudadanoRequest("Ana", "ana@example.com", larga, null, null, null)))
                    .containsExactly("MaximoBytesPassword");
            assertThat(codigos(protectora(larga))).containsExactly("MaximoBytesPassword");
            assertThat(codigos(new RestablecerPasswordRequest("t", larga))).containsExactly("MaximoBytesPassword");
        }
        for (String cabe : new String[]{ASCII_72, ENIES_36}) {
            assertThat(codigos(new RegistroCiudadanoRequest("Ana", "ana@example.com", cabe, null, null, null))).isEmpty();
            assertThat(codigos(protectora(cabe))).isEmpty();
            assertThat(codigos(new RestablecerPasswordRequest("t", cabe))).isEmpty();
        }
    }

    @Test
    @DisplayName("El mínimo sigue siendo de 8 caracteres, y ya no hay máximo en caracteres")
    void minimoSinMaximoDeCaracteres() {
        assertThat(codigos(new RestablecerPasswordRequest("t", "1234567"))).containsExactly("Size");
        assertThat(codigos(new RestablecerPasswordRequest("t", "12345678"))).isEmpty();
    }

    @Test
    @DisplayName("La red del codificador: 73 bytes son PasswordDemasiadoLargaException, no la IllegalArgumentException de BCrypt")
    void redDelCodificador() {
        PasswordEncoder codificador = new SecurityConfig(null, null).passwordEncoder();

        assertThatThrownBy(() -> codificador.encode(ASCII_73)).isInstanceOf(PasswordDemasiadoLargaException.class);
        assertThatThrownBy(() -> codificador.encode(ENIES_37)).isInstanceOf(PasswordDemasiadoLargaException.class);
        String hash = codificador.encode(ENIES_36);
        assertThat(codificador.matches(ENIES_36, hash)).isTrue();
        assertThat(codificador.matches(ASCII_73, hash)).as("matches no lanza: un login así es un 401").isFalse();

        // BCrypt trunca a 72 bytes: sin la red, la buena más un carácter entraba.
        String hash72 = codificador.encode(ASCII_72);
        assertThat(codificador.matches(ASCII_72, hash72)).isTrue();
        assertThat(codificador.matches(ASCII_73, hash72)).as("72 buenos y uno más").isFalse();
        assertThat(codificador.matches(ENIES_36 + "x", hash)).as("36 eñes buenas y una x").isFalse();
    }

    private static RegistroProtectoraRequest protectora(String password) {
        RegistroProtectoraRequest peticion = new RegistroProtectoraRequest();
        peticion.setNombre("Ana");
        peticion.setEmail("protectora@example.com");
        peticion.setPassword(password);
        peticion.setNombreOrganizacion("Patitas");
        peticion.setDireccion("Calle Mayor 1");
        peticion.setZonaGeografica("Madrid");
        return peticion;
    }

    private static <T> Set<String> codigos(T peticion) {
        Set<ConstraintViolation<T>> fallos = validador.validate(peticion);
        return fallos.stream()
                .map(fallo -> fallo.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName())
                .collect(Collectors.toSet());
    }
}
