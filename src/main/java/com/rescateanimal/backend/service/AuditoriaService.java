package com.rescateanimal.backend.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Registro de auditoría de los eventos de autenticación (informe ENS, C2):
 * qué pasó, a quién, desde dónde y con qué resultado. El cuándo es la marca de
 * tiempo de la línea.
 *
 * UNA LÍNEA POR EVENTO, EN SU PROPIO LOGGER Y CON CLAVE=VALOR:
 *
 *   evento=LOGIN resultado=CREDENCIALES_INVALIDAS usuario=42 ip=203.0.113.7
 *
 * El logger, com.rescateanimal.backend.auditoria, cuelga del paquete del
 * proyecto, así que el perfil prod lo escribe (INFO), y tiene nombre propio
 * para poder filtrarlo, llevarlo a otro destino o alertar sobre él sin
 * mezclarlo con la depuración. Los éxitos van en INFO; los rechazos, en WARN.
 *
 * QUÉ NO LLEGA NUNCA: el email, la contraseña ni el token. El usuario va por
 * su id, y cuando no hay cuenta —un login con un email que no existe— va "-":
 * el email que se probó es un dato personal, y de alguien que puede no ser
 * quien lo tecleó.
 *
 * LA IP ES LA DE LA PETICIÓN EN CURSO, la que calcula Tomcat (ver C1 en
 * application-prod.properties). Fuera de una petición —una tarea en segundo
 * plano— va "-".
 */
@Service
public class AuditoriaService {

    static final String LOGGER = "com.rescateanimal.backend.auditoria";

    private static final Logger AUDITORIA = LoggerFactory.getLogger(LOGGER);

    /**
     * Qué ha pasado.
     *
     * Los tres _PANEL son del panel web de gestión (/gestion/**), que tiene
     * sesión con cookie en vez de token: entrar, salir y la expulsión de una
     * sesión abierta cuya cuenta ya no puede estar en el panel (bloqueada,
     * rechazada, con la contraseña cambiada o inactiva demasiado tiempo). Van
     * aparte de LOGIN y LOGOUT para poder distinguir por dónde se entró.
     */
    public enum Evento {
        REGISTRO, LOGIN, LOGOUT, RECUPERACION_SOLICITADA, PASSWORD_RESTABLECIDA, LIMITE_INTENTOS,
        LOGIN_PANEL, LOGOUT_PANEL, EXPULSION_PANEL
    }

    /**
     * Con qué resultado. OK es el único que no es un rechazo.
     *
     * Un rechazo que la API también devuelve se llama aquí igual que su código
     * de error (CREDENCIALES_INVALIDAS, CUENTA_BLOQUEADA, PROTECTORA_PENDIENTE,
     * PROTECTORA_RECHAZADA, EMAIL_DUPLICADO, TOKEN_INVALIDO), para cruzar el log
     * con la respuesta sin una tabla de equivalencias. TOKEN_YA_USADO, SIN_CUENTA
     * y BLOQUEADO_POR_* son más finos que la respuesta a propósito: la API no los
     * distingue para no dar pistas a quien llama, y el log sí.
     *
     * Los del panel: SIN_ACCESO_AL_PANEL es un rol que no tiene panel (un
     * ciudadano); PASSWORD_CAMBIADA e INACTIVIDAD solo los produce la expulsión
     * de una sesión abierta.
     */
    public enum Resultado {
        OK,
        CREDENCIALES_INVALIDAS,
        CUENTA_BLOQUEADA,
        PROTECTORA_PENDIENTE,
        PROTECTORA_RECHAZADA,
        EMAIL_DUPLICADO,
        SIN_CUENTA,
        TOKEN_INVALIDO,
        TOKEN_YA_USADO,
        BLOQUEADO_POR_IP,
        BLOQUEADO_POR_CUENTA,
        SIN_ACCESO_AL_PANEL,
        PASSWORD_CAMBIADA,
        INACTIVIDAD
    }

    /** @param usuarioId la cuenta afectada, o null si no hay ninguna */
    public void registrar(Evento evento, Resultado resultado, Long usuarioId) {
        String usuario = usuarioId == null ? "-" : usuarioId.toString();
        if (resultado == Resultado.OK) {
            AUDITORIA.info("evento={} resultado={} usuario={} ip={}", evento, resultado, usuario, ipDeLaPeticion());
        } else {
            AUDITORIA.warn("evento={} resultado={} usuario={} ip={}", evento, resultado, usuario, ipDeLaPeticion());
        }
    }

    private static String ipDeLaPeticion() {
        RequestAttributes atributos = RequestContextHolder.getRequestAttributes();
        return atributos instanceof ServletRequestAttributes peticion
                ? peticion.getRequest().getRemoteAddr()
                : "-";
    }
}
