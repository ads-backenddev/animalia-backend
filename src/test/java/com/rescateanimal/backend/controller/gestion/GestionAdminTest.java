package com.rescateanimal.backend.controller.gestion;

import com.rescateanimal.backend.dto.request.CrearReporteRequest;
import com.rescateanimal.backend.dto.response.AnimalAdopcionResponse;
import com.rescateanimal.backend.model.Protectora;
import com.rescateanimal.backend.model.Usuario;
import com.rescateanimal.backend.model.enums.EstadoAnimal;
import com.rescateanimal.backend.model.enums.EstadoProtectora;
import com.rescateanimal.backend.model.enums.EstadoReporte;
import com.rescateanimal.backend.model.enums.MotivoReporte;
import com.rescateanimal.backend.model.enums.Rol;
import com.rescateanimal.backend.model.enums.TipoObjetivo;
import com.rescateanimal.backend.repository.ReporteRepository;
import com.rescateanimal.backend.service.ReporteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * La parte del administrador del panel web: protectoras pendientes, usuarios y
 * reportes, siempre por AdminService y con sus reglas.
 */
class GestionAdminTest extends GestionPruebaBase {

    private static final String PROTECTORAS = "/gestion/admin/protectoras";
    private static final String USUARIOS = "/gestion/admin/usuarios";

    @Autowired
    private ReporteService reporteService;
    @Autowired
    private ReporteRepository reporteRepository;

    private Usuario admin;
    private MockHttpSession sesion;

    @BeforeEach
    void preparar() throws Exception {
        admin = crearUsuario("admin", Rol.ADMIN);
        sesion = entrar(emailDe("admin"), PROTECTORAS);
    }

    @Override
    protected void limpiarDatos() {
        Long[] usuarios = usuariosCreados.toArray(Long[]::new);
        jdbc.update("DELETE FROM reporte WHERE usuario_id = ANY(?)", (Object) usuarios);
        super.limpiarDatos();
    }

    // ------------------------------------------------------------ Protectoras

    @Test
    @DisplayName("Las pendientes salen en la lista; aprobar la deja ACTIVA")
    void aprobar() throws Exception {
        Protectora pendiente = crearProtectora("pendiente", EstadoProtectora.PENDIENTE);

        mvc.perform(get(PROTECTORAS).session(sesion))
                .andExpect(content().string(containsString(pendiente.getNombreOrganizacion())))
                // Las dos acciones piden confirmación antes de enviarse (gestion.js).
                .andExpect(content().string(containsString(
                        "data-confirmar=\"¿Aprobar a " + pendiente.getNombreOrganizacion())))
                .andExpect(content().string(containsString(
                        "data-confirmar=\"¿Rechazar a " + pendiente.getNombreOrganizacion())));
        mvc.perform(post(PROTECTORAS + "/" + pendiente.getId() + "/aprobar").session(sesion).with(csrf()))
                .andExpect(redirectedUrl(PROTECTORAS));

        assertThat(protectoraRepository.findById(pendiente.getId()).orElseThrow().getEstado())
                .isEqualTo(EstadoProtectora.ACTIVA);
    }

    @Test
    @DisplayName("Rechazar exige el motivo del DTO; con él, la protectora queda RECHAZADA")
    void rechazar() throws Exception {
        Protectora pendiente = crearProtectora("pendiente", EstadoProtectora.PENDIENTE);

        mvc.perform(post(PROTECTORAS + "/" + pendiente.getId() + "/rechazar").session(sesion).with(csrf())
                        .param("motivo", "  "))
                .andExpect(flash().attribute("fallo", containsString("el motivo del rechazo es obligatorio")));
        assertThat(protectoraRepository.findById(pendiente.getId()).orElseThrow().getEstado())
                .isEqualTo(EstadoProtectora.PENDIENTE);

        mvc.perform(post(PROTECTORAS + "/" + pendiente.getId() + "/rechazar").session(sesion).with(csrf())
                        .param("motivo", "Documentación insuficiente"))
                .andExpect(redirectedUrl(PROTECTORAS));
        assertThat(protectoraRepository.findById(pendiente.getId()).orElseThrow().getEstado())
                .isEqualTo(EstadoProtectora.RECHAZADA);
    }

    @Test
    @DisplayName("Sin token CSRF, ni aprobar ni bloquear hacen nada")
    void sinCsrf() throws Exception {
        Protectora pendiente = crearProtectora("pendiente", EstadoProtectora.PENDIENTE);
        Usuario ciudadano = crearUsuario("ciudadano", Rol.CIUDADANO);

        mvc.perform(post(PROTECTORAS + "/" + pendiente.getId() + "/aprobar").session(sesion))
                .andExpect(status().isForbidden());
        mvc.perform(post(USUARIOS + "/" + ciudadano.getId() + "/bloquear").session(sesion).param("motivo", "x"))
                .andExpect(status().isForbidden());

        assertThat(protectoraRepository.findById(pendiente.getId()).orElseThrow().getEstado())
                .isEqualTo(EstadoProtectora.PENDIENTE);
        assertThat(usuarioRepository.findById(ciudadano.getId()).orElseThrow().getActivo()).isTrue();
    }

    @Test
    @DisplayName("Una protectora con sesión no puede usar las acciones del administrador")
    void protectoraNoAdministra() throws Exception {
        crearProtectora("activa", EstadoProtectora.ACTIVA);
        Protectora pendiente = crearProtectora("pendiente", EstadoProtectora.PENDIENTE);
        MockHttpSession deProtectora = entrar(emailDe("activa"), "/gestion/protectora/animales");

        mvc.perform(post(PROTECTORAS + "/" + pendiente.getId() + "/aprobar").session(deProtectora).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(protectoraRepository.findById(pendiente.getId()).orElseThrow().getEstado())
                .isEqualTo(EstadoProtectora.PENDIENTE);
    }

    // --------------------------------------------------------------- Usuarios

    @Test
    @DisplayName("Buscar por texto encuentra por nombre o email, sin distinguir mayúsculas, y combina con el estado")
    void buscar() throws Exception {
        Usuario ciudadano = crearUsuario("ciudadano", Rol.CIUDADANO);
        crearUsuario("otro", Rol.CIUDADANO);

        mvc.perform(get(USUARIOS).session(sesion).param("texto", ("ciudadano-" + sufijo).toUpperCase()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(ciudadano.getEmail())))
                .andExpect(content().string(not(containsString(emailDe("otro")))))
                .andExpect(content().string(containsString("data-confirmar=\"¿Bloquear a " + ciudadano.getNombre())));
        mvc.perform(get(USUARIOS).session(sesion).param("texto", "Prueba ciudadano"))
                .andExpect(content().string(containsString(ciudadano.getEmail())));
        mvc.perform(get(USUARIOS).session(sesion).param("texto", sufijo).param("activo", "false"))
                .andExpect(content().string(not(containsString(ciudadano.getEmail()))));
        // Un texto más largo que cualquier email no puede coincidir: 400 con la página del panel.
        mvc.perform(get(USUARIOS).session(sesion).param("texto", "x".repeat(151)))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(containsString("no puede superar los 150 caracteres")));
        mvc.perform(get(USUARIOS).session(sesion).param("texto", "x".repeat(150))).andExpect(status().isOk());
        // Un comodín de LIKE es un carácter más, no "cualquier cosa".
        mvc.perform(get(USUARIOS).session(sesion).param("texto", "%" + sufijo))
                .andExpect(content().string(not(containsString(ciudadano.getEmail()))));
    }

    @Test
    @DisplayName("Bloquear exige motivo, impide bloquearse a uno mismo, y bloquear una protectora retira sus animales")
    void bloquear() throws Exception {
        Protectora protectora = crearProtectora("activa", EstadoProtectora.ACTIVA);
        AnimalAdopcionResponse animal = animalDe(protectora, "Luna");
        Long cuenta = protectora.getUsuario().getId();

        mvc.perform(post(USUARIOS + "/" + cuenta + "/bloquear").session(sesion).with(csrf()).param("motivo", ""))
                .andExpect(flash().attribute("fallo", containsString("el motivo del bloqueo es obligatorio")));
        assertThat(usuarioRepository.findById(cuenta).orElseThrow().getActivo()).isTrue();

        mvc.perform(post(USUARIOS + "/" + admin.getId() + "/bloquear").session(sesion).with(csrf())
                        .param("motivo", "Prueba"))
                .andExpect(flash().attribute("fallo", containsString("No puedes bloquear tu propia cuenta")));

        mvc.perform(post(USUARIOS + "/" + cuenta + "/bloquear").session(sesion).with(csrf())
                        .param("motivo", "Publicaciones falsas").param("texto", sufijo))
                .andExpect(redirectedUrl(USUARIOS + "?texto=" + sufijo));
        assertThat(usuarioRepository.findById(cuenta).orElseThrow().getActivo()).isFalse();
        assertThat(animalAdopcionRepository.findById(animal.getId()).orElseThrow().getEstado())
                .isEqualTo(EstadoAnimal.RETIRADO);

        mvc.perform(post(USUARIOS + "/" + cuenta + "/desbloquear").session(sesion).with(csrf()))
                .andExpect(redirectedUrl(USUARIOS));
        assertThat(usuarioRepository.findById(cuenta).orElseThrow().getActivo()).isTrue();
    }

    // --------------------------------------------------------------- Reportes

    @Test
    @DisplayName("Los reportes pendientes salen en la lista; resolver los marca REVISADO y salen de ella")
    void resolverReporte() throws Exception {
        Usuario autor = crearUsuario("autor", Rol.CIUDADANO);
        Usuario reportado = crearUsuario("reportado", Rol.CIUDADANO);
        Long id = reporteService.reportar(
                new CrearReporteRequest(TipoObjetivo.USUARIO, reportado.getId(), null, MotivoReporte.ACOSO),
                autor.getId()).getId();

        mvc.perform(get("/gestion/admin/reportes").session(sesion))
                .andExpect(content().string(containsString(autor.getNombre())));
        mvc.perform(post("/gestion/admin/reportes/" + id + "/resolver").session(sesion).with(csrf()))
                .andExpect(redirectedUrl("/gestion/admin/reportes"));

        assertThat(reporteRepository.findById(id).orElseThrow().getEstado()).isEqualTo(EstadoReporte.REVISADO);
        mvc.perform(get("/gestion/admin/reportes").session(sesion))
                .andExpect(content().string(not(containsString(autor.getNombre()))));
    }
}
