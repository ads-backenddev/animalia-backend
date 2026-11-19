package com.rescateanimal.backend.dto.validacion;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Una contraseña nueva no puede ocupar más de 72 bytes en UTF-8.
 *
 * ES EL LÍMITE DE BCRYPT, no una preferencia: BCryptPasswordEncoder rechaza
 * con una excepción cualquier contraseña más larga, y antes de esta regla los
 * DTO admitían hasta 100 caracteres, así que una de 73 bytes —o 40 eñes, que
 * ocupan dos cada una— acababa en un 500. Se cuenta en BYTES y no en caracteres
 * porque es lo que cuenta BCrypt: 72 caracteres sin tildes caben, 37 eñes no.
 *
 * Un null pasa: lo que sea obligatorio lo dice @NotBlank. Cuando falla, la API
 * responde 400 PASSWORD_DEMASIADO_LARGA (GlobalExceptionHandler).
 */
@Documented
@Constraint(validatedBy = MaximoBytesPasswordValidator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
public @interface MaximoBytesPassword {

    /** El máximo de BCrypt. */
    int MAXIMO = 72;

    String message() default "la contraseña no puede ocupar más de 72 bytes: son 72 caracteres sin tildes, "
            + "y menos si lleva tildes, eñes o emojis, que ocupan más";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
