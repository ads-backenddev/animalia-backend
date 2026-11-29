package com.rescateanimal.backend.service;

import com.rescateanimal.backend.dto.response.PaginaResponse;
import com.rescateanimal.backend.dto.response.ProtectoraAdminResponse;
import com.rescateanimal.backend.dto.response.ReporteResponse;
import com.rescateanimal.backend.dto.response.UsuarioAdminResponse;
import com.rescateanimal.backend.exception.AutobloqueoException;
import com.rescateanimal.backend.exception.ParametrosInvalidosException;
import com.rescateanimal.backend.exception.ResourceNotFoundException;
import com.rescateanimal.backend.model.AnimalAdopcion;
import com.rescateanimal.backend.model.Avistamiento;
import com.rescateanimal.backend.model.Protectora;
import com.rescateanimal.backend.model.Reporte;
import com.rescateanimal.backend.model.Usuario;
import com.rescateanimal.backend.model.enums.EstadoAnimal;
import com.rescateanimal.backend.model.enums.EstadoAvistamiento;
import com.rescateanimal.backend.model.enums.EstadoProtectora;
import com.rescateanimal.backend.model.enums.EstadoReporte;
import com.rescateanimal.backend.model.enums.Rol;
import com.rescateanimal.backend.model.enums.TipoContenido;
import com.rescateanimal.backend.model.enums.TipoNotificacion;
import com.rescateanimal.backend.repository.AnimalAdopcionRepository;
import com.rescateanimal.backend.repository.AvistamientoRepository;
import com.rescateanimal.backend.repository.ProtectoraRepository;
import com.rescateanimal.backend.repository.ReporteRepository;
import com.rescateanimal.backend.repository.UsuarioAdminSpec;
import com.rescateanimal.backend.repository.UsuarioRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Lógica de administración: bloqueo de usuarios, verificación de protectoras,
 * revisión de reportes y retirada de publicaciones (RF-11).
 *
 * EL ROL ADMIN ES TODO EL PERMISO QUE HACE FALTA, y por eso aquí no hay una
 * segunda comprobación como la de las otras dos áreas del proyecto. En el
 * catálogo, "ser protectora" no basta para tocar un animal concreto —hay que ser
 * la suya—; en el panel, no basta con el rol porque además hay que estar
 * verificada. Administrar es distinto: no hay un subconjunto de usuarios que
 * sean "los tuyos", el ámbito del administrador es la plataforma entera. Lo
 * único que se comprueba de más es que nadie se bloquee a sí mismo.
 *
 * NADA SE BORRA FÍSICAMENTE. Retirar una publicación la deja en un estado
 * terminal —ELIMINADA, ELIMINADO o RETIRADO según la tabla— y bloquear una
 * cuenta la deja inoperativa, pero ninguna fila desaparece. El motivo es el
 * mismo en los dos casos: MATCH_REGISTRO y REPORTE apuntan a las publicaciones
 * con referencias polimórficas sin clave ajena, y nueve claves ajenas apuntan a
 * USUARIO. Borrar de verdad dejaría huérfanos chats, mensajes y reportes sin que
 * la base de datos pudiera impedirlo. El borrado real de datos personales es
 * otra cosa —RF-19, bloque 10— y tiene sus propias reglas.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminService {

    /** Tope de usuarios por página, por el mismo motivo que en el catálogo (RNF-02). */
    static final int MAXIMO_POR_PAGINA = 100;

    private final UsuarioRepository usuarioRepository;
    private final ProtectoraRepository protectoraRepository;
    private final ReporteRepository reporteRepository;
    private final AlertaService alertaService;
    private final AvistamientoRepository avistamientoRepository;
    private final AnimalAdopcionRepository animalAdopcionRepository;
    private final AnimalAdopcionService animalAdopcionService;
    private final NotificacionService notificacionService;
    private final FotoService fotoService;

    // ---------------------------------------------------------------------
    // Usuarios (RF-11)
    // ---------------------------------------------------------------------

    /**
     * Listado paginado de usuarios, con filtros opcionales por rol y por estado
     * de bloqueo.
     *
     * Los dos filtros son independientes y combinables; qué significa cada uno,
     * y por qué "activo" es un Boolean y no un boolean, lo describe
     * UsuarioAdminSpec.
     *
     * El orden es por alta descendente: lo más nuevo primero, que es lo que suele
     * necesitar mirarse. No es una cola de trabajo, a diferencia de las
     * protectoras pendientes y los reportes, que van al revés.
     */
    @Transactional(readOnly = true)
    public PaginaResponse<UsuarioAdminResponse> listarUsuarios(Rol rol, Boolean activo,
                                                               Pageable paginacion) {
        return listarUsuarios(rol, activo, null, paginacion);
    }

    /** El texto de búsqueda más largo: el del email (150), que es el campo más largo en que se busca. */
    static final int MAXIMO_TEXTO_BUSQUEDA = 150;

    /**
     * Lo mismo con una búsqueda por texto en el nombre o el email, la del panel
     * web de gestión (UsuarioAdminSpec). La API no la ofrece.
     *
     * @throws ParametrosInvalidosException si el texto pasa de MAXIMO_TEXTO_BUSQUEDA:
     *         no puede coincidir con nada y solo encarece el LIKE
     */
    @Transactional(readOnly = true)
    public PaginaResponse<UsuarioAdminResponse> listarUsuarios(Rol rol, Boolean activo, String texto,
                                                               Pageable paginacion) {
        if (texto != null && texto.trim().length() > MAXIMO_TEXTO_BUSQUEDA) {
            throw new ParametrosInvalidosException(
                    "El texto de búsqueda no puede superar los " + MAXIMO_TEXTO_BUSQUEDA + " caracteres");
        }

        PageRequest peticion = Paginas.acotada(paginacion, MAXIMO_POR_PAGINA,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));

        Page<Usuario> pagina = usuarioRepository.findAll(UsuarioAdminSpec.de(rol, activo, texto), peticion);

        return PaginaResponse.de(pagina, AdminService::aUsuarioAdminResponse);
    }

    /**
     * Bloquea una cuenta (RF-11): deja de poder iniciar sesión.
     *
     * QUIÉN LO HACE CUMPLIR NO ES ESTE MÉTODO. Aquí solo se pone el flag a false;
     * quien impide entrar es AuthService.verificarCuentaOperativa, que ya
     * rechazaba las cuentas inactivas con 403 CUENTA_BLOQUEADA desde el bloque de
     * autenticación, y JwtAuthFilter, que recarga el usuario en cada petición y
     * por tanto invalida de inmediato los tokens ya emitidos. Un bloqueo surte
     * efecto sin esperar a que caduque nada.
     *
     * Es idempotente: bloquear una cuenta ya bloqueada no cambia nada ni vuelve a
     * notificar. Repetir la acción no debe generarle al usuario un segundo aviso
     * de algo que ya sabía.
     *
     * NADIE SE BLOQUEA A SÍ MISMO. Es la única puerta sin retorno de este
     * service: una vez bloqueado no se puede iniciar sesión, así que un
     * administrador que se bloqueara perdería el acceso al panel y con él la
     * capacidad de desbloquearse. Solo saldría de ahí tocando la base de datos a
     * mano.
     */
    @Transactional
    public UsuarioAdminResponse bloquear(Long usuarioId, String motivo, Long adminId) {
        if (usuarioId.equals(adminId)) {
            throw new AutobloqueoException(
                    "No puedes bloquear tu propia cuenta: perderías el acceso al panel");
        }

        Usuario usuario = exigirUsuario(usuarioId);

        if (!Boolean.TRUE.equals(usuario.getActivo())) {
            log.debug("El usuario {} ya estaba bloqueado; la operación no cambia nada", usuarioId);
            return aUsuarioAdminResponse(usuario);
        }

        usuario.setActivo(false);
        // El motivo es texto libre del administrador y puede llevar nombres o
        // cualquier otro dato personal: no se escribe en el log (informe ENS,
        // C6). Queda que hubo uno, y de qué longitud.
        log.warn("El administrador {} ha bloqueado al usuario {} (motivo de {} caracteres, no se registra)",
                adminId, usuarioId, motivo == null ? 0 : motivo.length());

        retirarElCatalogoSiEsProtectora(usuario);

        notificar(usuario, TipoNotificacion.CUENTA_BLOQUEADA, null);
        return aUsuarioAdminResponse(usuario);
    }

    /**
     * Si la cuenta bloqueada era la de una protectora, su catálogo se retira.
     *
     * BLOQUEAR AMPLÍA SU EFECTO DESDE EL BLOQUE DE RF-06, y conviene decirlo
     * porque es un cambio de comportamiento y no una corrección interna: antes
     * este endpoint solo ponía activo = false. El agujero que cerró es que el
     * catálogo de adopción nunca ha mirado si la cuenta que publicó un animal
     * sigue viva, así que los animales de una protectora bloqueada seguían
     * DISPONIBLE, aparecían en el feed de swipe y admitían un deslizamiento a
     * favor: se abría un chat con una cuenta que ya no puede entrar y que por
     * tanto no va a responder nunca.
     *
     * Es el mismo argumento que la baja voluntaria ya aplicaba (RF-19), y ahora
     * pasa por el mismo método, no por una copia.
     *
     * SOLO PARA EL ROL PROTECTORA. Bloquear a un ciudadano no toca ningún
     * catálogo: sus alertas y avistamientos no son ofertas que alguien tenga que
     * atender, y retirarlas sería otra decisión distinta que RF-11 no pide.
     *
     * NO ES REVERSIBLE AL DESBLOQUEAR, y es deliberado: RETIRADO es terminal en
     * todo el proyecto —tampoco se vuelve de él a mano ni tras una adopción
     * fallida—, y devolver los animales al escaparate automáticamente reabriría
     * fichas cuyos matches son de otro ciclo. La protectora desbloqueada vuelve a
     * publicar lo que siga ofreciendo, que es una decisión suya y no del sistema.
     */
    private void retirarElCatalogoSiEsProtectora(Usuario usuario) {
        if (usuario.getRol() != Rol.PROTECTORA) {
            return;
        }

        protectoraRepository.findByUsuarioId(usuario.getId()).ifPresent(protectora ->
                animalAdopcionService.retirarTodosLosDisponibles(
                        protectora.getId(), "su cuenta ha sido bloqueada"));
    }

    /** Revierte el bloqueo (RF-11). Idempotente, igual que bloquear. */
    @Transactional
    public UsuarioAdminResponse desbloquear(Long usuarioId, Long adminId) {
        Usuario usuario = exigirUsuario(usuarioId);

        if (Boolean.TRUE.equals(usuario.getActivo())) {
            log.debug("El usuario {} ya estaba activo; la operación no cambia nada", usuarioId);
            return aUsuarioAdminResponse(usuario);
        }

        usuario.setActivo(true);
        log.info("El administrador {} ha desbloqueado al usuario {}", adminId, usuarioId);

        notificar(usuario, TipoNotificacion.CUENTA_DESBLOQUEADA, null);
        return aUsuarioAdminResponse(usuario);
    }

    // ---------------------------------------------------------------------
    // Verificación de protectoras (RF-11)
    // ---------------------------------------------------------------------

    /**
     * Cola de protectoras esperando verificación (RF-11).
     *
     * Más antiguas primero: es trabajo por atender, y una protectora PENDIENTE no
     * puede operar hasta que alguien la mire.
     */
    @Transactional(readOnly = true)
    public List<ProtectoraAdminResponse> listarPendientes() {
        return protectoraRepository.buscarPorEstadoConCuenta(EstadoProtectora.PENDIENTE).stream()
                .map(AdminService::aProtectoraAdminResponse)
                .toList();
    }

    /**
     * Aprueba una protectora: pasa a ACTIVA y ya puede operar (RF-11).
     *
     * EL SWITCH ES EXHAUSTIVO Y SIN RAMA POR DEFECTO, igual que el de
     * ProtectoraPanelService.exigirProtectoraActiva y por el mismo motivo: si
     * mañana se añade un estado al enum, esto deja de compilar en lugar de tomar
     * una decisión silenciosa sobre un caso que nadie pensó.
     *
     * Desde RECHAZADA también se aprueba, a propósito. Un rechazo no es una
     * condena: la protectora puede haber aportado la documentación que faltaba, y
     * sin este camino la única salida sería registrarse otra vez, perdiendo la
     * cuenta y todo lo que colgara de ella.
     */
    @Transactional
    public ProtectoraAdminResponse aprobarProtectora(Long protectoraId, Long adminId) {
        Protectora protectora = exigirProtectora(protectoraId);

        return switch (protectora.getEstado()) {
            case ACTIVA -> {
                log.debug("La protectora {} ya estaba activa; la operación no cambia nada",
                        protectoraId);
                yield aProtectoraAdminResponse(protectora);
            }

            case PENDIENTE, RECHAZADA -> {
                protectora.setEstado(EstadoProtectora.ACTIVA);
                log.info("El administrador {} ha aprobado la protectora {}", adminId, protectoraId);

                notificar(protectora.getUsuario(), TipoNotificacion.PROTECTORA_VERIFICADA,
                        protectoraId);
                yield aProtectoraAdminResponse(protectora);
            }
        };
    }

    /**
     * Rechaza una protectora: pasa a RECHAZADA y no puede operar (RF-11).
     *
     * Desde ACTIVA también, y no es un caso raro sino el de retirar una
     * verificación ya concedida cuando la organización deja de merecerla. Surte
     * efecto de inmediato: ProtectoraPanelService comprueba el estado en CADA
     * petición, precisamente para que un token emitido mientras estaba activa no
     * la deje seguir gestionando su panel hasta caducar.
     */
    @Transactional
    public ProtectoraAdminResponse rechazarProtectora(Long protectoraId, String motivo,
                                                      Long adminId) {

        Protectora protectora = exigirProtectora(protectoraId);

        return switch (protectora.getEstado()) {
            case RECHAZADA -> {
                log.debug("La protectora {} ya estaba rechazada; la operación no cambia nada",
                        protectoraId);
                yield aProtectoraAdminResponse(protectora);
            }

            case PENDIENTE -> {
                // Nunca llegó a estar verificada, así que no puede tener catálogo:
                // publicar exige un token, y una PENDIENTE no puede ni entrar.
                marcarRechazada(protectora, motivo, adminId);
                yield aProtectoraAdminResponse(protectora);
            }

            case ACTIVA -> {
                marcarRechazada(protectora, motivo, adminId);

                // Y ESTE ES EL CASO QUE AMPLÍA EL EFECTO DEL ENDPOINT. Estaba
                // operando, así que puede tener animales publicados; ver abajo.
                animalAdopcionService.retirarTodosLosDisponibles(
                        protectoraId, "se le ha retirado la verificación");
                yield aProtectoraAdminResponse(protectora);
            }
        };
    }

    /**
     * El rechazo en sí: cambiar el estado, dejarlo en el log y avisar.
     *
     * Separado de las dos ramas del switch porque es lo único que comparten. Lo
     * que las distingue es si había catálogo que retirar, que es lo que decide
     * cada rama.
     */
    private void marcarRechazada(Protectora protectora, String motivo, Long adminId) {
        protectora.setEstado(EstadoProtectora.RECHAZADA);
        // Sin el texto del motivo, por lo mismo que en bloquear (C6).
        log.warn("El administrador {} ha rechazado la protectora {} (motivo de {} caracteres, no se registra)",
                adminId, protectora.getId(), motivo == null ? 0 : motivo.length());

        notificar(protectora.getUsuario(), TipoNotificacion.PROTECTORA_RECHAZADA,
                protectora.getId());
    }

    // ---------------------------------------------------------------------
    // Reportes (RF-11, RF-26)
    // ---------------------------------------------------------------------

    /**
     * Reportes pendientes de revisar, más antiguos primero (RF-11, RF-26).
     *
     * Ya devuelve datos reales: POST /api/reportes existe desde el bloque 9 y
     * alimenta esta cola.
     */
    @Transactional(readOnly = true)
    public List<ReporteResponse> listarReportesPendientes() {
        return reporteRepository.buscarPorEstadoConAutor(EstadoReporte.PENDIENTE).stream()
                .map(ReporteService::aResponse)
                .toList();
    }

    /**
     * Marca un reporte como revisado (RF-11, RF-26).
     *
     * REVISADO SIGNIFICA "ATENDIDO", NO "TENÍA RAZÓN". Resolver un reporte es
     * sacarlo de la cola, y esa es toda su semántica: el administrador ya lo ha
     * mirado. Si además había que retirar la publicación, eso es otra decisión y
     * otro endpoint —DELETE /api/admin/publicaciones/{id}—, precisamente para que
     * revisar no arrastre consecuencias que nadie ha pedido. Por eso EstadoReporte
     * tiene dos valores y no tres: no hace falta distinguir "aceptado" de
     * "desestimado" para vaciar la cola, y fingir esa distinción obligaría a
     * mantenerla coherente con lo que se haya hecho por el otro lado.
     *
     * ES IDEMPOTENTE: resolver dos veces deja el mismo estado y no vuelve a
     * notificar. Sin esa comprobación, un doble clic mandaría dos avisos por el
     * mismo caso.
     *
     * SE AVISA A QUIEN REPORTÓ, no a quien fue reportado. El tipo
     * REPORTE_RESUELTO existe en el enum desde el primer esquema esperando esto.
     * Al reportado no se le dice nada porque un reporte revisado y desestimado no
     * es un hecho que le concierna, y decírselo convertiría cada denuncia
     * infundada en un aviso de que alguien la presentó.
     */
    @Transactional
    public ReporteResponse resolverReporte(Long reporteId, Long adminId) {
        Reporte reporte = reporteRepository.findById(reporteId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "El reporte " + reporteId + " no existe"));

        if (reporte.getEstado() == EstadoReporte.REVISADO) {
            log.debug("El reporte {} ya estaba revisado; la operación no cambia nada", reporteId);
            return ReporteService.aResponse(reporte);
        }

        reporte.setEstado(EstadoReporte.REVISADO);
        log.info("El administrador {} ha marcado como revisado el reporte {}", adminId, reporteId);

        notificar(reporte.getUsuario(), TipoNotificacion.REPORTE_RESUELTO, reporte.getId());

        return ReporteService.aResponse(reporte);
    }

    // ---------------------------------------------------------------------
    // Retirada de publicaciones (RF-11)
    // ---------------------------------------------------------------------

    /**
     * Retira una publicación que incumple las normas (RF-11).
     *
     * HACE FALTA EL TIPO ADEMÁS DEL ID, y no es un capricho de la firma: el id de
     * una publicación solo es único dentro de su tabla, así que el 7 existe a la
     * vez como alerta, como avistamiento y como animal. Sin discriminador este
     * endpoint no puede saber qué se le está pidiendo retirar. TipoContenido
     * existe exactamente para esto —lo dice docs/api-rest.md al justificar por qué
     * se añadió— y es también lo que guarda REPORTE junto a su objetivo, de modo
     * que el administrador puede pasar aquí el par que le llega del reporte.
     *
     * NINGUNO DE LOS TRES SE BORRA. Cada tabla tiene su estado terminal y se usa
     * el suyo: ELIMINADA en alerta, ELIMINADO en avistamiento, RETIRADO en animal.
     * Borrar de verdad dejaría huérfanos los MATCH_REGISTRO que apuntan a la
     * publicación —referencia polimórfica, sin clave ajena que lo impida— y con
     * ellos su chat y sus mensajes, que desaparecerían de la lista de su dueño sin
     * un solo aviso. El razonamiento completo está en EstadoAvistamiento.
     *
     * EL SWITCH ES UNA EXPRESIÓN, Y ESO NO ES UN DETALLE DE ESTILO. Java solo
     * exige exhaustividad a los switch que producen un valor; un switch de
     * sentencia sobre un enum compila igual de bien al que le falta un caso, y
     * entonces la llamada lo atravesaría sin ejecutar ninguna rama y este método
     * volvería como si hubiera retirado algo, con el controller respondiendo 204
     * sobre una publicación intacta. Por eso cada retirarX devuelve si cambió
     * algo y el switch se asigna: así un TipoContenido nuevo rompe la
     * compilación aquí, que es lo que se pretendía desde el principio.
     *
     * Es idempotente en los tres casos: retirar lo ya retirado no cambia nada.
     */
    @Transactional
    public void retirarPublicacion(TipoContenido tipo, Long publicacionId, Long adminId) {
        boolean retirada = switch (tipo) {
            // La alerta la retira su propio service, que es quien sabe que hay que
            // quitar el marcador del mapa (AlertaService.retirarPorModeracion).
            case ALERTA -> alertaService.retirarPorModeracion(publicacionId, adminId);
            case AVISTAMIENTO -> retirarAvistamiento(publicacionId, adminId);
            case ADOPCION -> retirarAnimal(publicacionId, adminId);
        };

        if (!retirada) {
            log.debug("La publicación {} de tipo {} ya estaba retirada", publicacionId, tipo);
        }
    }

    /**
     * Pasa el avistamiento a ELIMINADO.
     *
     * Su UPDATE toma la fila en exclusiva (FOR NO KEY UPDATE en PostgreSQL) y
     * choca con el FOR SHARE con que el dueño la lee al deslizarla
     * (AvistamientoRepository.bloquearParaDeslizar): con un match en curso, la
     * moderación espera a que confirme; si la moderación va primero, el match
     * espera y ve el ELIMINADO.
     *
     * SU FOTO SE BORRA, como la de una alerta moderada (informe ENS, C9): si
     * no la usa nada más, la fila de FOTO ahora y el archivo tras el commit
     * (FotoService.retirarDeAvistamientoModerado). Antes se conservaba, y lo
     * retirado seguía servido en /fotos para quien tuviera el enlace. Esa fila
     * es lo último que toma la moderación, después del avistamiento, y no la
     * toca nadie que bloquee el avistamiento —el match no toca FOTO—, así que
     * sigue sin poder cerrar un ciclo con el match, que bloquea la alerta antes
     * que el avistamiento (MatchService.deslizar). Ni la alerta ni su foto se
     * tocan.
     *
     * @return true si esta llamada lo retiró, false si ya lo estaba.
     */
    private boolean retirarAvistamiento(Long avistamientoId, Long adminId) {
        Avistamiento avistamiento = avistamientoRepository.findById(avistamientoId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "El avistamiento " + avistamientoId + " no existe"));

        if (avistamiento.getEstado() == EstadoAvistamiento.ELIMINADO) {
            return false;
        }

        avistamiento.setEstado(EstadoAvistamiento.ELIMINADO);
        String foto = avistamiento.getFotoUrl();
        if (foto != null) {
            avistamiento.setFotoUrl(null);
            fotoService.retirarDeAvistamientoModerado(foto, avistamiento.getUsuario().getId(), avistamientoId);
        }
        log.warn("El administrador {} ha retirado el avistamiento {} por incumplir las normas",
                adminId, avistamientoId);
        return true;
    }

    /** @return true si esta llamada lo retiró, false si ya lo estaba. */
    private boolean retirarAnimal(Long animalId, Long adminId) {
        AnimalAdopcion animal = animalAdopcionRepository.findById(animalId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "El animal " + animalId + " no existe"));

        if (animal.getEstado() == EstadoAnimal.RETIRADO) {
            return false;
        }

        // Se usa RETIRADO, el mismo estado con el que una protectora saca un
        // animal de su catálogo, y no uno nuevo para la retirada por moderación.
        // Para todo lo que lee el catálogo la consecuencia es idéntica —deja de
        // ofrecerse— y quién lo retiró queda en el log. Un estado más solo
        // añadiría una rama que ninguna consulta necesita distinguir.
        animal.setEstado(EstadoAnimal.RETIRADO);
        log.warn("El administrador {} ha retirado el animal {} por incumplir las normas",
                adminId, animalId);
        return true;
    }

    // ---------------------------------------------------------------------
    // Apoyo
    // ---------------------------------------------------------------------

    private Usuario exigirUsuario(Long usuarioId) {
        return usuarioRepository.findById(usuarioId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "El usuario " + usuarioId + " no existe"));
    }

    private Protectora exigirProtectora(Long protectoraId) {
        return protectoraRepository.buscarConCuenta(protectoraId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "La protectora " + protectoraId + " no existe"));
    }

    /**
     * Avisa al afectado, sin dejar que un fallo del aviso deshaga la decisión.
     *
     * NotificacionService crea el aviso tras el commit, en su propia
     * transacción y capturando cualquier fallo de esa escritura: un error
     * insertándolo no arrastra al bloqueo o la aprobación, y una decisión que se
     * deshace no deja un aviso de algo que no pasó. Este catch cubre lo único
     * que queda, un fallo antes de programar el aviso. Es el mismo trato que
     * AlertaService da al aviso a la zona, y por el mismo motivo: la decisión
     * del administrador vale por sí sola, el aviso es su consecuencia.
     */
    private void notificar(Usuario destinatario, TipoNotificacion tipo, Long referenciaId) {
        try {
            notificacionService.notificarDecisionAdministrativa(destinatario, tipo, referenciaId);
        } catch (RuntimeException e) {
            log.error("No se pudo notificar {} al usuario {}", tipo, destinatario.getId(), e);
        }
    }

    private static UsuarioAdminResponse aUsuarioAdminResponse(Usuario usuario) {
        return UsuarioAdminResponse.builder()
                .id(usuario.getId())
                .nombre(usuario.getNombre())
                .email(usuario.getEmail())
                .rol(usuario.getRol())
                .activo(usuario.getActivo())
                .areaGeografica(usuario.getAreaGeografica())
                .createdAt(usuario.getCreatedAt())
                .build();
    }

    private static ProtectoraAdminResponse aProtectoraAdminResponse(Protectora protectora) {
        Usuario cuenta = protectora.getUsuario();

        return ProtectoraAdminResponse.builder()
                .id(protectora.getId())
                .nombreOrganizacion(protectora.getNombreOrganizacion())
                .direccion(protectora.getDireccion())
                .zonaGeografica(protectora.getZonaGeografica())
                .estado(protectora.getEstado())
                .usuarioId(cuenta.getId())
                .usuarioNombre(cuenta.getNombre())
                .usuarioEmail(cuenta.getEmail())
                .createdAt(protectora.getCreatedAt())
                .build();
    }

    // EL MAPEADOR DE REPORTES VIVE EN ReporteService, no aquí. Existió una copia
    // en esta clase mientras la de allí no existía; ahora sería una segunda
    // versión de la misma decisión —qué se enseña de un reporte y qué no— y esa
    // decisión tiene consecuencias de privacidad: el objetivo se devuelve como un
    // par (tipo, id), nunca con los datos de la persona reportada. Dos copias es
    // como una acaba enseñando de más.
}
