package com.rescateanimal.backend.exception;

import com.rescateanimal.backend.dto.validacion.MaximoBytesPassword;

/**
 * Una contraseña de más de 72 bytes llegó a codificarse: BCrypt no la admite.
 * La para antes @MaximoBytesPassword en cada DTO; esta es la red del
 * codificador (SecurityConfig) por si un DTO nuevo olvida la anotación. Se
 * traduce a 400 PASSWORD_DEMASIADO_LARGA en GlobalExceptionHandler.
 */
public class PasswordDemasiadoLargaException extends RuntimeException {

    public static final String CODIGO = "PASSWORD_DEMASIADO_LARGA";

    public PasswordDemasiadoLargaException() {
        super("la contraseña no puede ocupar más de " + MaximoBytesPassword.MAXIMO + " bytes");
    }
}
