package com.rescateanimal.backend.dto.validacion;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.nio.charset.StandardCharsets;

/** Cuenta los bytes en UTF-8, que es como los cuenta BCrypt. */
public class MaximoBytesPasswordValidator implements ConstraintValidator<MaximoBytesPassword, CharSequence> {

    @Override
    public boolean isValid(CharSequence valor, ConstraintValidatorContext contexto) {
        return valor == null || cabe(valor.toString());
    }

    /** Si la contraseña cabe en BCrypt. También lo usa el codificador de SecurityConfig. */
    public static boolean cabe(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= MaximoBytesPassword.MAXIMO;
    }
}
