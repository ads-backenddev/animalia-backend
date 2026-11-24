package com.rescateanimal.backend.service;

import com.rescateanimal.backend.dto.request.LoginRequest;
import com.rescateanimal.backend.dto.request.RecuperarPasswordRequest;
import com.rescateanimal.backend.dto.request.RegistroCiudadanoRequest;
import com.rescateanimal.backend.dto.request.RegistroProtectoraRequest;
import com.rescateanimal.backend.dto.request.RestablecerPasswordRequest;
import com.rescateanimal.backend.dto.response.LoginResponse;
import com.rescateanimal.backend.dto.response.ProtectoraResponse;
import com.rescateanimal.backend.dto.response.UsuarioResponse;
import com.rescateanimal.backend.exception.CredencialesInvalidasException;
import com.rescateanimal.backend.exception.CuentaNoAutorizadaException;
import com.rescateanimal.backend.exception.EmailYaRegistradoException;
import com.rescateanimal.backend.exception.TokenInvalidoException;
import com.rescateanimal.backend.model.Protectora;
import com.rescateanimal.backend.model.Usuario;
import com.rescateanimal.backend.model.enums.EstadoProtectora;
import com.rescateanimal.backend.model.enums.Idioma;
import com.rescateanimal.backend.model.enums.Rol;
import com.rescateanimal.backend.repository.ProtectoraRepository;
import com.rescateanimal.backend.repository.UsuarioRepository;
import com.rescateanimal.backend.security.JwtService;
import com.rescateanimal.backend.security.UsuarioPrincipal;
import com.rescateanimal.backend.service.AuditoriaService.Evento;
import com.rescateanimal.backend.service.AuditoriaService.Resultado;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

/**
 * Lógica de registro, login, logout y recuperación de contraseña
 * (RF-01, RF-13, RF-16, RF-17).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    /** El idioma con el que nace una cuenta que no elige ninguno. La lista vive en Idioma. */
    private static final String IDIOMA_POR_DEFECTO = Idioma.POR_DEFECTO.getCodigo();

    /**
     * Hash BCrypt de una contraseña arbitraria, usado solo para gastar el mismo
     * tiempo de cómputo cuando el email del login no existe. Nunca se compara
     * con una credencial real.
     */
    private static final String HASH_DESCARTE =
            "$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy";

    private final UsuarioRepository usuarioRepository;
    private final ProtectoraRepository protectoraRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TokenRevocadoService tokenRevocadoService;
    private final EmailService emailService;
    private final AnonimizacionService anonimizacionService;
    /** Los eventos de autenticación quedan en el registro de auditoría (informe ENS, C2). */
    private final AuditoriaService auditoria;

    // ---------------------------------------------------------------------
    // Registro (RF-01)
    // ---------------------------------------------------------------------

    /** Alta de un ciudadano: cuenta activa desde el primer momento. */
    @Transactional
    public UsuarioResponse registrarCiudadano(RegistroCiudadanoRequest peticion) {
        verificarEmailLibre(peticion.getEmail());

        Usuario usuario = new Usuario();
        usuario.setNombre(peticion.getNombre());
        usuario.setEmail(normalizarEmail(peticion.getEmail()));
        usuario.setPasswordHash(passwordEncoder.encode(peticion.getPassword()));
        usuario.setTelefono(peticion.getTelefono());
        usuario.setAreaGeografica(peticion.getAreaGeografica());
        usuario.setRol(Rol.CIUDADANO);
        usuario.setIdioma(idiomaDe(peticion.getIdioma()));
        usuario.setActivo(true);

        Usuario guardado = usuarioRepository.save(usuario);
        auditoria.registrar(Evento.REGISTRO, Resultado.OK, guardado.getId());
        return aUsuarioResponse(guardado);
    }

    /**
     * Alta de una protectora: crea la cuenta y su organización en estado
     * PENDIENTE. La cuenta queda activa, pero el login se rechaza mientras la
     * protectora no esté verificada por el administrador (RF-11).
     */
    @Transactional
    public ProtectoraResponse registrarProtectora(RegistroProtectoraRequest peticion) {
        verificarEmailLibre(peticion.getEmail());

        Usuario usuario = new Usuario();
        usuario.setNombre(peticion.getNombre());
        usuario.setEmail(normalizarEmail(peticion.getEmail()));
        usuario.setPasswordHash(passwordEncoder.encode(peticion.getPassword()));
        usuario.setTelefono(peticion.getTelefono());
        usuario.setAreaGeografica(peticion.getZonaGeografica());
        usuario.setRol(Rol.PROTECTORA);
        usuario.setIdioma(IDIOMA_POR_DEFECTO);
        usuario.setActivo(true);
        Usuario guardado = usuarioRepository.save(usuario);

        Protectora protectora = new Protectora();
        protectora.setUsuario(guardado);
        protectora.setNombreOrganizacion(peticion.getNombreOrganizacion());
        protectora.setDireccion(peticion.getDireccion());
        protectora.setZonaGeografica(peticion.getZonaGeografica());
        protectora.setEstado(EstadoProtectora.PENDIENTE);
        // Ausente equivale a "no": quien no responda queda como organización, que
        // es el caso mayoritario y el que conserva el histórico intacto. Ver
        // RegistroProtectoraRequest.esPersonaFisica.
        protectora.setEsPersonaFisica(Boolean.TRUE.equals(peticion.getEsPersonaFisica()));

        ProtectoraResponse creada = aProtectoraResponse(protectoraRepository.save(protectora));
        auditoria.registrar(Evento.REGISTRO, Resultado.OK, guardado.getId());
        return creada;
    }

    // ---------------------------------------------------------------------
    // Login y logout (RF-13, RF-16)
    // ---------------------------------------------------------------------

    /**
     * Valida las credenciales y emite el token de acceso.
     *
     * La comprobación de la contraseña se hace aquí con el PasswordEncoder en
     * lugar de delegar en el AuthenticationManager, porque hace falta distinguir
     * tres desenlaces con códigos HTTP distintos: credenciales incorrectas (401),
     * cuenta bloqueada (403) y protectora sin verificar (403).
     */
    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest peticion) {
        Usuario usuario = comprobarCredenciales(peticion.getEmail(), peticion.getPassword(), Evento.LOGIN);

        JwtService.TokenAcceso token = jwtService.generarTokenAcceso(UsuarioPrincipal.de(usuario));
        auditoria.registrar(Evento.LOGIN, Resultado.OK, usuario.getId());

        return LoginResponse.builder()
                .token(token.token())
                .tipo("Bearer")
                .expiraEn(token.expiraEn())
                .usuario(aUsuarioResponse(usuario))
                .build();
    }

    /**
     * Las comprobaciones del login, comunes a la API y al panel web: la
     * contraseña (con el mismo coste de BCrypt exista o no la cuenta) y que la
     * cuenta pueda operar. Cada rechazo queda en la auditoría con el evento de
     * quien llama.
     */
    private Usuario comprobarCredenciales(String email, String password, Evento evento) {
        Optional<Usuario> encontrado = usuarioRepository.findByEmail(normalizarEmail(email));

        if (encontrado.isEmpty()) {
            // Se compara igualmente contra un hash de descarte. Sin esto, un email
            // inexistente respondería sin pagar los ~100 ms de BCrypt y el tiempo
            // de respuesta delataría qué cuentas existen.
            passwordEncoder.matches(password, HASH_DESCARTE);
            auditoria.registrar(evento, Resultado.CREDENCIALES_INVALIDAS, null);
            throw new CredencialesInvalidasException("Email o contraseña incorrectos");
        }

        Usuario usuario = encontrado.get();
        if (!passwordEncoder.matches(password, usuario.getPasswordHash())) {
            auditoria.registrar(evento, Resultado.CREDENCIALES_INVALIDAS, usuario.getId());
            throw new CredencialesInvalidasException("Email o contraseña incorrectos");
        }

        try {
            verificarCuentaOperativa(usuario);
        } catch (CuentaNoAutorizadaException e) {
            // Los códigos de verificarCuentaOperativa son los nombres de Resultado.
            auditoria.registrar(evento, Resultado.valueOf(e.getCodigo()), usuario.getId());
            throw e;
        }
        return usuario;
    }

    // ---------------------------------------------------------------------
    // Panel web de gestión (/gestion/**)
    // ---------------------------------------------------------------------

    /** El código con el que se rechaza a un rol sin panel; es también un Resultado. */
    public static final String SIN_ACCESO_AL_PANEL = "SIN_ACCESO_AL_PANEL";

    /**
     * El login del panel web: las mismas comprobaciones que el de la API y,
     * además, el rol. Solo tienen panel las protectoras (ACTIVAS, que ya lo
     * exige verificarCuentaOperativa) y los administradores; un ciudadano con la
     * contraseña buena recibe SIN_ACCESO_AL_PANEL, no una sesión.
     *
     * No emite token: la sesión la abre Spring Security con lo que devuelve. El
     * principal va SIN el hash de la contraseña, porque vive en la sesión
     * durante toda ella y no lo necesita nadie.
     *
     * @throws CredencialesInvalidasException email o contraseña incorrectos
     * @throws CuentaNoAutorizadaException    bloqueada, protectora sin verificar
     *                                        o rol sin panel
     */
    @Transactional(readOnly = true)
    public UsuarioPrincipal loginPanel(String email, String password) {
        Usuario usuario = comprobarCredenciales(email, password, Evento.LOGIN_PANEL);

        if (!tienePanel(usuario.getRol())) {
            auditoria.registrar(Evento.LOGIN_PANEL, Resultado.SIN_ACCESO_AL_PANEL, usuario.getId());
            throw new CuentaNoAutorizadaException(SIN_ACCESO_AL_PANEL,
                    "El panel de gestión es solo para protectoras y administradores");
        }

        auditoria.registrar(Evento.LOGIN_PANEL, Resultado.OK, usuario.getId());
        return new UsuarioPrincipal(usuario.getId(), usuario.getEmail(), null, usuario.getRol(),
                true, usuario.getPasswordChangedAt());
    }

    /**
     * Por qué una sesión del panel ya abierta tiene que cerrarse, o vacío si
     * puede seguir. Se pregunta en cada petición: la sesión dura hasta 30
     * minutos de inactividad, y en ese tiempo el administrador puede bloquear la
     * cuenta o rechazar la protectora.
     *
     * Son las mismas reglas del login, leídas otra vez de la base de datos, más
     * dos que solo tienen sentido con una sesión abierta: que el rol sea el
     * mismo con el que se entró y que la contraseña no haya cambiado desde
     * entonces (igual que un token emitido antes del cambio deja de valer).
     *
     * @param inicioSesion cuándo se entró, para compararlo con el cambio de contraseña
     */
    @Transactional(readOnly = true)
    public Optional<Resultado> motivoParaCerrarSesionPanel(Long usuarioId, Rol rolDeLaSesion,
                                                           Instant inicioSesion) {
        Optional<Usuario> encontrado = usuarioRepository.findById(usuarioId);
        if (encontrado.isEmpty()) {
            return Optional.of(Resultado.SIN_CUENTA);
        }
        Usuario usuario = encontrado.get();
        try {
            verificarCuentaOperativa(usuario);
        } catch (CuentaNoAutorizadaException e) {
            return Optional.of(Resultado.valueOf(e.getCodigo()));
        }
        if (usuario.getRol() != rolDeLaSesion || !tienePanel(usuario.getRol())) {
            return Optional.of(Resultado.SIN_ACCESO_AL_PANEL);
        }
        if (!UsuarioPrincipal.de(usuario).tokenEmitidoSigueVigente(inicioSesion)) {
            return Optional.of(Resultado.PASSWORD_CAMBIADA);
        }
        return Optional.empty();
    }

    private static boolean tienePanel(Rol rol) {
        return rol == Rol.PROTECTORA || rol == Rol.ADMIN;
    }

    /**
     * Invalida el token en curso (RF-16). Es idempotente: cerrar sesión con un
     * token ya caducado o ya revocado no es un error para el cliente.
     */
    public void logout(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        try {
            Claims claims = jwtService.validarYExtraer(token, JwtService.TIPO_ACCESO);
            tokenRevocadoService.revocar(jwtService.getJti(claims), jwtService.getExpiracion(claims));
            // El token lleva el email, no el id: el registro de auditoría va por id.
            auditoria.registrar(Evento.LOGOUT, Resultado.OK,
                    usuarioRepository.findByEmail(jwtService.getEmail(claims)).map(Usuario::getId).orElse(null));
        } catch (TokenInvalidoException e) {
            log.debug("Logout con un token que ya no era válido: {}", e.getMessage());
            auditoria.registrar(Evento.LOGOUT, Resultado.TOKEN_INVALIDO, null);
        }
    }

    // ---------------------------------------------------------------------
    // Recuperación de contraseña (RF-17)
    // ---------------------------------------------------------------------

    /**
     * Envía el enlace de restablecimiento al email registrado.
     *
     * No revela si el email existe: cuando no hay cuenta, el método termina en
     * silencio y el controller responde 204 igualmente. De lo contrario el
     * endpoint sería un oráculo para enumerar las cuentas de la plataforma.
     */
    @Transactional(readOnly = true)
    public void solicitarRecuperacion(RecuperarPasswordRequest peticion) {
        Optional<Usuario> usuario = usuarioRepository.findByEmail(normalizarEmail(peticion.getEmail()));
        if (usuario.isEmpty()) {
            log.debug("Solicitud de recuperación para un email sin cuenta");
            auditoria.registrar(Evento.RECUPERACION_SOLICITADA, Resultado.SIN_CUENTA, null);
            return;
        }
        auditoria.registrar(Evento.RECUPERACION_SOLICITADA, Resultado.OK, usuario.get().getId());
        String token = jwtService.generarTokenReset(usuario.get().getEmail());
        emailService.enviarEnlaceRecuperacion(usuario.get().getEmail(), usuario.get().getNombre(), token);
    }

    /**
     * Fija la nueva contraseña a partir del token del enlace y lo revoca, de modo
     * que el enlace del correo sirve una sola vez aunque aún no haya caducado.
     */
    @Transactional
    public void restablecerPassword(RestablecerPasswordRequest peticion) {
        Claims claims;
        try {
            claims = jwtService.validarYExtraer(peticion.getToken(), JwtService.TIPO_RESET);
        } catch (TokenInvalidoException e) {
            auditoria.registrar(Evento.PASSWORD_RESTABLECIDA, Resultado.TOKEN_INVALIDO, null);
            throw e;
        }

        String jti = jwtService.getJti(claims);
        if (tokenRevocadoService.estaRevocado(jti)) {
            auditoria.registrar(Evento.PASSWORD_RESTABLECIDA, Resultado.TOKEN_YA_USADO, null);
            throw new TokenInvalidoException("Este enlace de recuperación ya se ha utilizado");
        }

        Optional<Usuario> encontrado = usuarioRepository.findByEmail(jwtService.getEmail(claims));
        if (encontrado.isEmpty()) {
            auditoria.registrar(Evento.PASSWORD_RESTABLECIDA, Resultado.TOKEN_INVALIDO, null);
            throw new TokenInvalidoException("El token no es válido o ha caducado");
        }
        Usuario usuario = encontrado.get();

        // Una cuenta bloqueada por el administrador no puede operar, tampoco para
        // cambiarse la contraseña (RF-11).
        if (!Boolean.TRUE.equals(usuario.getActivo())) {
            auditoria.registrar(Evento.PASSWORD_RESTABLECIDA, Resultado.CUENTA_BLOQUEADA, usuario.getId());
            throw new CuentaNoAutorizadaException("CUENTA_BLOQUEADA",
                    "Tu cuenta ha sido bloqueada por un administrador");
        }

        // Comprobación persistente del "un solo uso": un enlace emitido antes del
        // último cambio de contraseña ya no vale, aunque la lista de tokens
        // revocados se haya perdido al reiniciar la aplicación.
        if (!UsuarioPrincipal.de(usuario).tokenEmitidoSigueVigente(jwtService.getEmitidoEn(claims))) {
            auditoria.registrar(Evento.PASSWORD_RESTABLECIDA, Resultado.TOKEN_YA_USADO, usuario.getId());
            throw new TokenInvalidoException("Este enlace de recuperación ya no es válido");
        }

        usuario.setPasswordHash(passwordEncoder.encode(peticion.getNuevaPassword()));
        // Invalida de golpe todos los tokens de acceso ya emitidos: si la cuenta
        // estaba comprometida, el atacante pierde el acceso al instante (RF-17).
        usuario.setPasswordChangedAt(Instant.now());
        usuarioRepository.save(usuario);

        tokenRevocadoService.revocar(jti, jwtService.getExpiracion(claims));
        auditoria.registrar(Evento.PASSWORD_RESTABLECIDA, Resultado.OK, usuario.getId());
    }

    // ---------------------------------------------------------------------
    // Apoyo
    // ---------------------------------------------------------------------

    /**
     * Rechaza el registro si el email ya está tomado, y también si lo estuvo.
     *
     * LA SEGUNDA COMPROBACIÓN ES LA INTERESANTE. Al darse de baja, el email se
     * sustituye por un hash suyo (RF-19, ver AnonimizacionService), así que la
     * dirección original ya no aparece en ninguna fila y la primera comprobación
     * la daría por libre. Dejar que otro la registrara sería un problema real: en
     * cada conversación que la persona de baja dejó abierta, el interlocutor
     * seguiría viendo el mismo hilo, y quien escribiera desde esa dirección
     * pasaría por ser la misma persona con la que estuvo hablando. El histórico se
     * conserva justo para que esas conversaciones sigan teniendo sentido, y esto
     * lo volvería del revés.
     *
     * Se busca el email anonimizado en vez del original: es determinista, así que
     * calcularlo y preguntar si existe basta para reconocerlo sin haber guardado
     * la dirección en ninguna parte.
     *
     * El mensaje es el mismo en los dos casos, a propósito. Distinguir "ya
     * registrado" de "perteneció a una cuenta dada de baja" convertiría este
     * endpoint en una forma de averiguar quién se ha ido de la plataforma.
     */
    private void verificarEmailLibre(String email) {
        String normalizado = normalizarEmail(email);

        // NADIE SE REGISTRA EN EL DOMINIO RESERVADO DE LAS CUENTAS BORRADAS, y
        // esto no es celo de más: ese dominio es donde acaban los emails
        // anonimizados, y son deterministas. Sin esta comprobación, quien conociera
        // el email de otra persona podía calcular su hash, registrarse con esa
        // dirección y dejar una mina: el día que la víctima quisiera darse de baja,
        // el UPDATE de su email chocaría contra el índice único y la baja fallaría
        // con un 409 incomprensible. Es decir, se le podía impedir ejercer RF-19 de
        // forma indefinida, y sin que el mensaje de error dijera por qué.
        if (anonimizacionService.esDominioReservado(normalizado)) {
            log.warn("Intento de registro en el dominio reservado de cuentas eliminadas");
            auditoria.registrar(Evento.REGISTRO, Resultado.EMAIL_DUPLICADO, null);
            throw new EmailYaRegistradoException("Ya existe una cuenta con ese email");
        }

        // El || corta: si el email ya está en uso no hace falta calcular el hash
        // ni volver a consultar. La segunda comprobación solo interesa cuando la
        // dirección parece libre, que es justo el caso en el que puede no estarlo.
        if (usuarioRepository.existsByEmail(normalizado)
                || usuarioRepository.existsByEmail(anonimizacionService.emailAnonimizado(normalizado))) {

            auditoria.registrar(Evento.REGISTRO, Resultado.EMAIL_DUPLICADO, null);
            throw new EmailYaRegistradoException("Ya existe una cuenta con ese email");
        }
    }

    /**
     * El idioma con el que nace la cuenta, siempre uno de los admitidos.
     *
     * Un código no reconocido cae al por defecto en vez de rechazar el registro:
     * el idioma es opcional en el alta y equivocarse en él no es motivo para
     * impedir que alguien se dé de alta. Quien quiera cambiarlo tiene
     * PUT /api/usuarios/me/idioma, que sí responde 400 y dice cuáles valen, porque
     * ahí el idioma es lo único que se está pidiendo.
     *
     * Antes se guardaba tal cual lo mandara el cliente, con el único límite de
     * diez caracteres: "klingon" era un idioma perfectamente válido para la base
     * de datos, y nadie lo habría notado hasta ir a traducir la interfaz.
     */
    private static String idiomaDe(String codigo) {
        return Idioma.desdeCodigo(codigo).orElse(Idioma.POR_DEFECTO).getCodigo();
    }

    /** Los emails se guardan en minúsculas para que el login no dependa de cómo se teclee. */
    private String normalizarEmail(String email) {
        return email == null ? null : email.trim().toLowerCase();
    }

    /** Traduce a 403 los dos motivos por los que una cuenta válida no puede entrar. */
    private void verificarCuentaOperativa(Usuario usuario) {
        if (!Boolean.TRUE.equals(usuario.getActivo())) {
            throw new CuentaNoAutorizadaException("CUENTA_BLOQUEADA",
                    "Tu cuenta ha sido bloqueada por un administrador");
        }
        if (usuario.getRol() == Rol.PROTECTORA) {
            EstadoProtectora estado = protectoraRepository.findByUsuarioId(usuario.getId())
                    .map(Protectora::getEstado)
                    .orElse(EstadoProtectora.PENDIENTE);
            if (estado == EstadoProtectora.PENDIENTE) {
                throw new CuentaNoAutorizadaException("PROTECTORA_PENDIENTE",
                        "Tu protectora está pendiente de verificación por un administrador");
            }
            if (estado == EstadoProtectora.RECHAZADA) {
                throw new CuentaNoAutorizadaException("PROTECTORA_RECHAZADA",
                        "La solicitud de tu protectora ha sido rechazada");
            }
        }
    }

    private UsuarioResponse aUsuarioResponse(Usuario usuario) {
        return UsuarioResponse.builder()
                .id(usuario.getId())
                .nombre(usuario.getNombre())
                .email(usuario.getEmail())
                .telefono(usuario.getTelefono())
                .areaGeografica(usuario.getAreaGeografica())
                .fotoUrl(usuario.getFotoUrl())
                .rol(usuario.getRol())
                .idioma(usuario.getIdioma())
                .activo(usuario.getActivo())
                .createdAt(usuario.getCreatedAt())
                .build();
    }

    /**
     * SIN valoracionMedia, que ya no es ni un campo del DTO. Este método es el
     * único que construye un ProtectoraResponse, y lo hace al registrar una
     * protectora: una que acaba de nacer no tiene ninguna valoración por
     * definición, así que el campo valía siempre null. Se copiaba de
     * PROTECTORA.valoracion_media, columna que se eliminó en V9; el campo del DTO
     * se retiró en el bloque de RF-06, cuando quedó claro que el directorio no
     * iba a usarlo. La media se lee donde de verdad existe (ValoracionService).
     */
    private ProtectoraResponse aProtectoraResponse(Protectora protectora) {
        return ProtectoraResponse.builder()
                .id(protectora.getId())
                .nombreOrganizacion(protectora.getNombreOrganizacion())
                .direccion(protectora.getDireccion())
                .zonaGeografica(protectora.getZonaGeografica())
                .estado(protectora.getEstado())
                .createdAt(protectora.getCreatedAt())
                .usuario(aUsuarioResponse(protectora.getUsuario()))
                .build();
    }
}
