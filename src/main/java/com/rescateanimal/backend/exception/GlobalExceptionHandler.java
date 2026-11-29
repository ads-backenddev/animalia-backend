package com.rescateanimal.backend.exception;

import com.rescateanimal.backend.dto.response.ErrorResponse;
import com.rescateanimal.backend.dto.validacion.MaximoBytesPassword;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Punto único de traducción de excepciones a respuestas HTTP.
 *
 * Ningún controller captura excepciones: lanzan (o dejan propagar) las del
 * paquete exception/ y aquí se decide el código y el cuerpo, con el formato
 * documentado en docs/api-rest.md.
 *
 * Extiende ResponseEntityExceptionHandler por un motivo concreto: el resolver de
 * @RestControllerAdvice se ejecuta ANTES que el de Spring MVC, así que un
 * @ExceptionHandler(Exception.class) suelto interceptaría también las
 * excepciones propias del framework y convertiría en 500 lo que debe ser 400
 * (JSON malformado), 404 (ruta inexistente) o 405 (método no permitido).
 * Heredando de esta clase, esas excepciones conservan su código correcto y aquí
 * solo se reescribe el cuerpo para que tengan el mismo formato que el resto.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    /** PostgreSQL: lock_not_available, la espera de un bloqueo superó lock_timeout. */
    static final String SQLSTATE_ESPERA_VENCIDA = "55P03";
    /** PostgreSQL: deadlock_detected, esta transacción se deshizo para romper un interbloqueo. */
    static final String SQLSTATE_INTERBLOQUEO = "40P01";

    // ---------------------------------------------------------------------
    // Excepciones de Spring MVC: se conserva su código y se unifica el cuerpo
    // ---------------------------------------------------------------------

    /**
     * 400 — validación de un @Valid fallida: se detalla campo a campo.
     *
     * Con código propio, PASSWORD_DEMASIADO_LARGA, cuando una contraseña nueva
     * pasa de los 72 bytes de BCrypt (@MaximoBytesPassword): es la única regla
     * que el cliente no puede deducir contando caracteres, y la app necesita
     * reconocerla para explicarla. El cuerpo es el mismo, con errores.
     */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {

        Map<String, String> errores = new HashMap<>();
        boolean passwordDemasiadoLarga = false;
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            errores.put(error.getField(), error.getDefaultMessage());
            passwordDemasiadoLarga |= MaximoBytesPassword.class.getSimpleName().equals(error.getCode());
        }
        ErrorResponse cuerpo = base(HttpStatus.BAD_REQUEST,
                passwordDemasiadoLarga ? PasswordDemasiadoLargaException.CODIGO : "VALIDACION",
                "Los datos enviados no son válidos", ruta(request));
        cuerpo.setErrores(errores);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(cuerpo);
    }

    /**
     * Reescribe el cuerpo de todas las demás excepciones que ya gestiona
     * ResponseEntityExceptionHandler (body ilegible, método no soportado, ruta
     * inexistente, media type...), respetando el código que Spring determinó.
     */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {

        HttpStatus estado = HttpStatus.valueOf(statusCode.value());
        return ResponseEntity.status(estado)
                .body(base(estado, codigoDe(estado), mensajeDe(estado), ruta(request)));
    }

    /**
     * 413 — el archivo de POST /api/fotos pasa de spring.servlet.multipart.
     *
     * Spring ya responde 413 por su cuenta; se sobrescribe para darle un código
     * propio y un mensaje que diga el límite, en vez del genérico "ERROR".
     */
    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(
            MaxUploadSizeExceededException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {

        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                .body(base(HttpStatus.CONTENT_TOO_LARGE, "FOTO_DEMASIADO_GRANDE",
                        "La foto no puede superar los 5 MB", ruta(request)));
    }

    /** 400 — parámetro de ruta o query con un tipo que no encaja. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> tipoIncorrecto(MethodArgumentTypeMismatchException ex,
                                                        WebRequest request) {
        return respuesta(HttpStatus.BAD_REQUEST, "PARAMETRO_INVALIDO",
                "El parámetro '" + ex.getName() + "' no tiene un valor válido", request);
    }

    // ---------------------------------------------------------------------
    // Excepciones de negocio
    // ---------------------------------------------------------------------

    /** 400 — combinación de parámetros de consulta que no tiene sentido. */
    @ExceptionHandler(ParametrosInvalidosException.class)
    public ResponseEntity<ErrorResponse> parametrosInvalidos(ParametrosInvalidosException ex,
                                                             WebRequest request) {
        return respuesta(HttpStatus.BAD_REQUEST, "PARAMETRO_INVALIDO", ex.getMessage(), request);
    }

    /** 400 — el archivo subido no es un JPEG o PNG que se pueda leer. */
    @ExceptionHandler(FotoNoValidaException.class)
    public ResponseEntity<ErrorResponse> fotoNoValida(FotoNoValidaException ex, WebRequest request) {
        return respuesta(HttpStatus.BAD_REQUEST, "FOTO_NO_VALIDA", ex.getMessage(), request);
    }

    /**
     * 400 — una contraseña de más de 72 bytes que llegó al codificador sin pasar
     * por @MaximoBytesPassword. No debería pasar; si pasa, es un 400 y no el 500
     * que daría BCrypt. Mismo cuerpo que el de la validación.
     */
    @ExceptionHandler(PasswordDemasiadoLargaException.class)
    public ResponseEntity<ErrorResponse> passwordDemasiadoLarga(PasswordDemasiadoLargaException ex,
                                                                WebRequest request) {
        ErrorResponse cuerpo = base(HttpStatus.BAD_REQUEST, PasswordDemasiadoLargaException.CODIGO,
                "Los datos enviados no son válidos", ruta(request));
        cuerpo.setErrores(Map.of("password", ex.getMessage()));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(cuerpo);
    }

    /**
     * 400 — el fotoUrl no es una foto subida por quien la envía. Mismo cuerpo
     * que un @Valid fallido sobre ese campo: para el cliente es lo mismo.
     */
    @ExceptionHandler(FotoUrlNoValidaException.class)
    public ResponseEntity<ErrorResponse> fotoUrlNoValida(FotoUrlNoValidaException ex, WebRequest request) {
        ErrorResponse cuerpo = base(HttpStatus.BAD_REQUEST, "VALIDACION",
                "Los datos enviados no son válidos", ruta(request));
        cuerpo.setErrores(Map.of("fotoUrl", ex.getMessage()));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(cuerpo);
    }

    /**
     * 400 — los datos de un animal del panel web, validados tras subir su foto
     * (GestionAnimalesService). Mismo cuerpo que un @Valid fallido.
     */
    @ExceptionHandler(AnimalNoValidoException.class)
    public ResponseEntity<ErrorResponse> animalNoValido(AnimalNoValidoException ex, WebRequest request) {
        ErrorResponse cuerpo = base(HttpStatus.BAD_REQUEST, "VALIDACION",
                "Los datos enviados no son válidos", ruta(request));
        cuerpo.setErrores(ex.getErrores());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(cuerpo);
    }

    /** 400 — la operación no encaja en el dominio (deslizar lo propio, tipo no soportado). */
    @ExceptionHandler(OperacionNoPermitidaException.class)
    public ResponseEntity<ErrorResponse> operacionNoPermitida(OperacionNoPermitidaException ex,
                                                              WebRequest request) {
        return respuesta(HttpStatus.BAD_REQUEST, ex.getCodigo(), ex.getMessage(), request);
    }

    /** 400 — token de restablecimiento manipulado, caducado o ya usado (RF-17). */
    @ExceptionHandler(TokenInvalidoException.class)
    public ResponseEntity<ErrorResponse> tokenInvalido(TokenInvalidoException ex, WebRequest request) {
        return respuesta(HttpStatus.BAD_REQUEST, "TOKEN_INVALIDO", ex.getMessage(), request);
    }

    /** 401 — email o contraseña incorrectos (RF-13). */
    @ExceptionHandler(CredencialesInvalidasException.class)
    public ResponseEntity<ErrorResponse> credenciales(CredencialesInvalidasException ex,
                                                      WebRequest request) {
        return respuesta(HttpStatus.UNAUTHORIZED, "CREDENCIALES_INVALIDAS", ex.getMessage(), request);
    }

    /** 403 — cuenta bloqueada o protectora sin verificar (RF-01, RF-11). */
    @ExceptionHandler(CuentaNoAutorizadaException.class)
    public ResponseEntity<ErrorResponse> cuentaNoAutorizada(CuentaNoAutorizadaException ex,
                                                            WebRequest request) {
        return respuesta(HttpStatus.FORBIDDEN, ex.getCodigo(), ex.getMessage(), request);
    }

    /** 403 — nadie desliza su propia publicación, ni para match ni para descarte. */
    @ExceptionHandler(PublicacionPropiaException.class)
    public ResponseEntity<ErrorResponse> publicacionPropia(PublicacionPropiaException ex,
                                                           WebRequest request) {
        return respuesta(HttpStatus.FORBIDDEN, "PUBLICACION_PROPIA", ex.getMessage(), request);
    }

    /** 403 — un administrador no puede bloquear su propia cuenta (RF-11). */
    @ExceptionHandler(AutobloqueoException.class)
    public ResponseEntity<ErrorResponse> autobloqueo(AutobloqueoException ex, WebRequest request) {
        return respuesta(HttpStatus.FORBIDDEN, "AUTOBLOQUEO", ex.getMessage(), request);
    }

    /** 403 — el usuario no es ninguno de los dos participantes del chat (RF-12). */
    @ExceptionHandler(ChatAjenoException.class)
    public ResponseEntity<ErrorResponse> chatAjeno(ChatAjenoException ex, WebRequest request) {
        return respuesta(HttpStatus.FORBIDDEN, "CHAT_AJENO", ex.getMessage(), request);
    }

    /** 403 — valorar una protectora con la que nunca se ha tratado (RF-23). */
    @ExceptionHandler(SinInteraccionPreviaException.class)
    public ResponseEntity<ErrorResponse> sinInteraccionPrevia(SinInteraccionPreviaException ex,
                                                              WebRequest request) {
        return respuesta(HttpStatus.FORBIDDEN, "SIN_INTERACCION_PREVIA", ex.getMessage(), request);
    }

    /** 403 — el animal en adopción pertenece a otra protectora (RF-07). */
    @ExceptionHandler(AnimalAjenoException.class)
    public ResponseEntity<ErrorResponse> animalAjeno(AnimalAjenoException ex, WebRequest request) {
        return respuesta(HttpStatus.FORBIDDEN, "ANIMAL_AJENO", ex.getMessage(), request);
    }

    /** 403 — el avistamiento cuelga de una alerta de otro: solo su dueño lo desliza. */
    @ExceptionHandler(AlertaAjenaException.class)
    public ResponseEntity<ErrorResponse> alertaAjena(AlertaAjenaException ex, WebRequest request) {
        return respuesta(HttpStatus.FORBIDDEN, "ALERTA_AJENA", ex.getMessage(), request);
    }

    /**
     * 403 — sin permiso, por dos caminos que el cliente ve igual:
     * - rol insuficiente para el endpoint, lo que lanza @PreAuthorize;
     * - un recurso de otro usuario sin código propio, lo que lanzan los
     *   services: una alerta ajena al editarla, retirarla, cerrarla o pedir su
     *   feed o sus descartados (AlertaService, AvistamientoService) y la
     *   notificación de otro al marcarla leída (NotificacionService).
     * Los recursos ajenos que el cliente necesita distinguir tienen excepción
     * y código propios (ALERTA_AJENA, CHAT_AJENO, ANIMAL_AJENO).
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> accesoDenegado(AccessDeniedException ex, WebRequest request) {
        return respuesta(HttpStatus.FORBIDDEN, "ACCESO_DENEGADO",
                "No tienes permiso para realizar esta operación", request);
    }

    /** 404 — el recurso solicitado no existe. */
    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> noEncontrado(ResourceNotFoundException ex,
                                                      WebRequest request) {
        return respuesta(HttpStatus.NOT_FOUND, "NO_ENCONTRADO", ex.getMessage(), request);
    }

    /** 409 — el email ya tiene cuenta (RF-01). */
    @ExceptionHandler(EmailYaRegistradoException.class)
    public ResponseEntity<ErrorResponse> emailDuplicado(EmailYaRegistradoException ex,
                                                        WebRequest request) {
        return respuesta(HttpStatus.CONFLICT, "EMAIL_DUPLICADO", ex.getMessage(), request);
    }

    /**
     * 409 — ya hay una alerta equivalente en la zona (RF-25).
     *
     * El cuerpo incluye la alerta existente: el requisito pide redirigir al
     * ciudadano hacia ella, no solo impedirle publicar.
     */
    @ExceptionHandler(AlertaDuplicadaException.class)
    public ResponseEntity<ErrorResponse> alertaDuplicada(AlertaDuplicadaException ex,
                                                         WebRequest request) {
        ErrorResponse cuerpo = base(HttpStatus.CONFLICT, "ALERTA_DUPLICADA",
                ex.getMessage(), ruta(request));
        cuerpo.setAlertaExistente(ex.getAlertaExistente());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(cuerpo);
    }

    /** 409 — el usuario ya había deslizado esa publicación (RF-08, RF-15). */
    @ExceptionHandler(PublicacionYaDeslizadaException.class)
    public ResponseEntity<ErrorResponse> publicacionYaDeslizada(PublicacionYaDeslizadaException ex,
                                                                WebRequest request) {
        return respuesta(HttpStatus.CONFLICT, "SWIPE_DUPLICADO", ex.getMessage(), request);
    }

    /**
     * 429 — cuota diaria de matches agotada (RF-24).
     *
     * El cuerpo lleva el límite y el momento de reinicio: el requisito pide
     * decirle al usuario que podrá continuar al día siguiente, y el cliente no
     * debería tener que deducir esa hora por su cuenta.
     */
    @ExceptionHandler(LimiteMatchesAlcanzadoException.class)
    public ResponseEntity<ErrorResponse> limiteAlcanzado(LimiteMatchesAlcanzadoException ex,
                                                         WebRequest request) {
        ErrorResponse cuerpo = base(HttpStatus.TOO_MANY_REQUESTS, "LIMITE_MATCHES_ALCANZADO",
                ex.getMessage(), ruta(request));
        cuerpo.setLimiteDiario(ex.getLimiteDiario());
        cuerpo.setReiniciaEn(ex.getReiniciaEn());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(cuerpo);
    }

    /** 429 — cupo diario de subidas de fotos agotado. Mismo cuerpo que el de matches. */
    @ExceptionHandler(LimiteFotosAlcanzadoException.class)
    public ResponseEntity<ErrorResponse> limiteFotosAlcanzado(LimiteFotosAlcanzadoException ex,
                                                              WebRequest request) {
        ErrorResponse cuerpo = base(HttpStatus.TOO_MANY_REQUESTS, "LIMITE_FOTOS_ALCANZADO",
                ex.getMessage(), ruta(request));
        cuerpo.setLimiteDiario(ex.getLimiteDiario());
        cuerpo.setReiniciaEn(ex.getReiniciaEn());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(cuerpo);
    }

    /**
     * 429 — cupo diario de avistamientos de un usuario en una misma alerta
     * agotado. Mismo cuerpo que el de matches.
     */
    @ExceptionHandler(LimiteAvistamientosAlcanzadoException.class)
    public ResponseEntity<ErrorResponse> limiteAvistamientosAlcanzado(LimiteAvistamientosAlcanzadoException ex,
                                                                     WebRequest request) {
        ErrorResponse cuerpo = base(HttpStatus.TOO_MANY_REQUESTS, "LIMITE_AVISTAMIENTOS_ALCANZADO",
                ex.getMessage(), ruta(request));
        cuerpo.setLimiteDiario(ex.getLimiteDiario());
        cuerpo.setReiniciaEn(ex.getReiniciaEn());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(cuerpo);
    }

    /**
     * 409 — choque contra una restricción única de la base de datos.
     *
     * Cubre la ventana entre comprobar que un email está libre e insertarlo: con
     * dos registros simultáneos del mismo email, el segundo llega aquí y debe
     * responder 409 como el resto de duplicados, no 500.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> integridad(DataIntegrityViolationException ex,
                                                    WebRequest request) {
        log.warn("Violación de integridad en {}: {}", ruta(request), ex.getMostSpecificCause().getMessage());
        return respuesta(HttpStatus.CONFLICT, "CONFLICTO",
                "La operación choca con un registro ya existente", request);
    }

    /**
     * 409 — otra operación tiene bloqueado el recurso y no lo ha soltado dentro
     * de la espera máxima (spring.jpa.properties.jakarta.persistence.lock.timeout).
     *
     * Llega cuando PostgreSQL cancela la espera de un bloqueo de fila —SQLState
     * 55P03, que Spring traduce a CannotAcquireLockException— y también si
     * PostgreSQL elige esta transacción para deshacer un interbloqueo. Las dos
     * son subclases de PessimisticLockingFailureException.
     *
     * 409 y no 503 ni 423. El conflicto es con el estado de ESE recurso, ahora
     * mismo, y reintentar en unos segundos lo resuelve: es lo que significa 409.
     * 503 diría que el servicio entero no está disponible, y un cliente podría
     * dejar de llamar a todos los endpoints; 423 es de WebDAV y ningún cliente
     * HTTP corriente lo trata aparte. El código RECURSO_OCUPADO lo distingue de
     * los demás 409 (duplicados), que no se arreglan reintentando.
     *
     * AL CLIENTE LE DA IGUAL, AL LOG NO. Una espera vencida es carga normal:
     * warn. Un interbloqueo no debería pasar nunca —ninguna ruta pide en orden
     * contrario los bloqueos de una alerta, sus avistamientos y los cupos
     * (tabla de orden de bloqueo de docs/api-rest.md §6)—, así que si
     * pasa es un error de orden de bloqueos que hay que ir a buscar: error, con
     * la traza. Se distinguen por el SQLState de PostgreSQL y no por la clase de
     * la excepción, porque la clase depende de cómo la traduzcan Hibernate y
     * Spring, y el SQLState es lo que dijo la base de datos. Cualquier otro
     * estado tampoco se espera, y se registra como error.
     */
    @ExceptionHandler(PessimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> recursoOcupado(PessimisticLockingFailureException ex,
                                                        WebRequest request) {
        String sqlState = sqlStateDe(ex);
        if (SQLSTATE_ESPERA_VENCIDA.equals(sqlState)) {
            log.warn("Bloqueo no conseguido a tiempo en {}: {}", ruta(request), ex.getMostSpecificCause().getMessage());
        } else if (SQLSTATE_INTERBLOQUEO.equals(sqlState)) {
            log.error("Interbloqueo en {}: hay dos rutas que toman los bloqueos en orden distinto",
                    ruta(request), ex);
        } else {
            log.error("Fallo de bloqueo inesperado en {} (SQLState {})", ruta(request), sqlState, ex);
        }
        return respuesta(HttpStatus.CONFLICT, "RECURSO_OCUPADO",
                "Otra operación está modificando este recurso; vuelve a intentarlo en unos segundos", request);
    }

    /**
     * 500 — cualquier fallo no previsto. Se registra la traza completa en el log
     * pero al cliente solo le llega un mensaje genérico, para no filtrar detalles
     * internos ni datos personales (RNF-10).
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> noControlada(Exception ex, WebRequest request) {
        log.error("Error no controlado en {}", ruta(request), ex);
        return respuesta(HttpStatus.INTERNAL_SERVER_ERROR, "ERROR_INTERNO",
                "Se ha producido un error inesperado", request);
    }

    // ---------------------------------------------------------------------
    // Apoyo
    // ---------------------------------------------------------------------

    private ResponseEntity<ErrorResponse> respuesta(HttpStatus estado, String codigo,
                                                    String mensaje, WebRequest request) {
        return ResponseEntity.status(estado).body(base(estado, codigo, mensaje, ruta(request)));
    }

    private ErrorResponse base(HttpStatus estado, String codigo, String mensaje, String ruta) {
        return ErrorResponse.builder()
                .timestamp(Instant.now())
                .status(estado.value())
                .error(estado.getReasonPhrase())
                .codigo(codigo)
                .mensaje(mensaje)
                .ruta(ruta)
                .build();
    }

    /** El SQLState del primer SQLException de la cadena de causas, o null. */
    private static String sqlStateDe(Throwable ex) {
        for (Throwable causa = ex; causa != null; causa = causa.getCause()) {
            if (causa instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    private String ruta(WebRequest request) {
        return request instanceof ServletWebRequest servlet
                ? servlet.getRequest().getRequestURI()
                : request.getDescription(false);
    }

    private String codigoDe(HttpStatus estado) {
        return switch (estado) {
            case BAD_REQUEST -> "PETICION_INVALIDA";
            case NOT_FOUND -> "NO_ENCONTRADO";
            case METHOD_NOT_ALLOWED -> "METODO_NO_PERMITIDO";
            case UNSUPPORTED_MEDIA_TYPE -> "TIPO_NO_SOPORTADO";
            default -> "ERROR";
        };
    }

    private String mensajeDe(HttpStatus estado) {
        return switch (estado) {
            case BAD_REQUEST -> "La petición no se ha podido interpretar";
            case NOT_FOUND -> "El recurso solicitado no existe";
            case METHOD_NOT_ALLOWED -> "Método no permitido para esta ruta";
            case UNSUPPORTED_MEDIA_TYPE -> "Formato de contenido no soportado";
            default -> estado.getReasonPhrase();
        };
    }
}
