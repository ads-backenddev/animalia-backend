package com.rescateanimal.backend.security;

import com.rescateanimal.backend.exception.CredencialesInvalidasException;
import com.rescateanimal.backend.exception.CuentaNoAutorizadaException;
import com.rescateanimal.backend.service.AuthService;
import lombok.Getter;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;

/**
 * Autenticación del formulario de login del panel web (/gestion/login).
 *
 * NO COMPRUEBA NADA POR SU CUENTA: delega en AuthService.loginPanel, que aplica
 * exactamente las reglas del login de la API (la contraseña con su límite de 72
 * bytes, la cuenta bloqueada, la protectora sin verificar) más el rol. Lo único
 * que hace aquí es traducir: las excepciones de negocio a la que Spring Security
 * espera, y el principal a la autenticación que guarda la sesión.
 *
 * NO ES UN BEAN, a propósito. Un AuthenticationProvider en el contexto pasaría a
 * ser el del AuthenticationManager global de Spring Boot, que no es asunto del
 * panel. Lo crea GestionSecurityConfig solo para su cadena.
 */
public class GestionAuthenticationProvider implements AuthenticationProvider {

    private final AuthService authService;

    public GestionAuthenticationProvider(AuthService authService) {
        this.authService = authService;
    }

    @Override
    public Authentication authenticate(Authentication peticion) {
        String email = peticion.getName();
        String password = peticion.getCredentials() == null ? null : peticion.getCredentials().toString();
        try {
            UsuarioPrincipal usuario = authService.loginPanel(email, password);
            UsernamePasswordAuthenticationToken autenticado =
                    UsernamePasswordAuthenticationToken.authenticated(usuario, null, usuario.getAuthorities());
            autenticado.setDetails(peticion.getDetails());
            return autenticado;
        } catch (CredencialesInvalidasException e) {
            throw new AccesoRechazado("CREDENCIALES_INVALIDAS", e);
        } catch (CuentaNoAutorizadaException e) {
            throw new AccesoRechazado(e.getCodigo(), e);
        }
    }

    @Override
    public boolean supports(Class<?> tipo) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(tipo);
    }

    /**
     * El rechazo con el código de la API (CREDENCIALES_INVALIDAS,
     * CUENTA_BLOQUEADA, PROTECTORA_PENDIENTE, PROTECTORA_RECHAZADA o
     * SIN_ACCESO_AL_PANEL), que la página de login traduce a un mensaje.
     */
    @Getter
    public static class AccesoRechazado extends AuthenticationException {
        private final String codigo;

        AccesoRechazado(String codigo, Throwable causa) {
            super(causa.getMessage(), causa);
            this.codigo = codigo;
        }
    }
}
