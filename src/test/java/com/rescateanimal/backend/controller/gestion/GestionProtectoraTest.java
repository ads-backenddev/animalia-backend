package com.rescateanimal.backend.controller.gestion;

import com.jayway.jsonpath.JsonPath;
import com.rescateanimal.backend.dto.request.ActualizarAnimalRequest;
import com.rescateanimal.backend.dto.request.CrearAnimalRequest;
import com.rescateanimal.backend.dto.request.CrearMatchRequest;
import com.rescateanimal.backend.dto.request.EnviarMensajeRequest;
import com.rescateanimal.backend.exception.AnimalAjenoException;
import com.rescateanimal.backend.exception.CuentaNoAutorizadaException;
import com.rescateanimal.backend.dto.response.AnimalAdopcionResponse;
import com.rescateanimal.backend.dto.response.MatchResponse;
import com.rescateanimal.backend.model.AnimalAdopcion;
import com.rescateanimal.backend.model.Protectora;
import com.rescateanimal.backend.model.Usuario;
import com.rescateanimal.backend.model.enums.EstadoAnimal;
import com.rescateanimal.backend.model.enums.EstadoProtectora;
import com.rescateanimal.backend.model.enums.Rol;
import com.rescateanimal.backend.model.enums.Tamanyo;
import com.rescateanimal.backend.model.enums.TipoPublicacion;
import com.rescateanimal.backend.repository.FotoRepository;
import com.rescateanimal.backend.service.ChatService;
import com.rescateanimal.backend.service.GestionAnimalesService;
import com.rescateanimal.backend.service.MensajeService;
import com.rescateanimal.backend.service.MatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * La parte de la protectora del panel web: sus animales, los interesados y el
 * chat, y que nada de eso deje ver ni tocar lo de otra protectora cambiando el
 * id de la URL.
 */
class GestionProtectoraTest extends GestionPruebaBase {

    private static final String ANIMALES = "/gestion/protectora/animales";

    @Autowired
    private MatchService matchService;
    @Autowired
    private ChatService chatService;
    @Autowired
    private GestionAnimalesService gestionAnimalesService;
    @Autowired
    private MensajeService mensajeService;
    @Autowired
    private FotoRepository fotoRepository;

    private Protectora protectoraA;
    private Protectora protectoraB;
    private Usuario ciudadano;
    private MockHttpSession sesionA;
    private MockHttpSession sesionB;

    @BeforeEach
    void preparar() throws Exception {
        protectoraA = crearProtectora("a", EstadoProtectora.ACTIVA);
        protectoraB = crearProtectora("b", EstadoProtectora.ACTIVA);
        ciudadano = crearUsuario("ciudadano", Rol.CIUDADANO);
        sesionA = entrar(emailDe("a"), ANIMALES);
        sesionB = entrar(emailDe("b"), ANIMALES);
    }

    // ------------------------------------------------------------- Apoyo

    /** El ciudadano hace match por la app con el animal: abre el chat. */
    private Long chatDelCiudadanoCon(AnimalAdopcionResponse animal) {
        MatchResponse match = matchService.deslizar(
                new CrearMatchRequest(animal.getId(), TipoPublicacion.ADOPCION, true), ciudadano.getId());
        return match.getChatId();
    }

    private static MockMultipartFile foto(byte[] contenido) {
        return new MockMultipartFile("foto", "foto.png", "image/png", contenido);
    }

    // ------------------------------------------------------------ Animales

    @Test
    @DisplayName("El listado enseña sus animales y no los de otra protectora")
    void listadoSoloLosSuyos() throws Exception {
        animalDe(protectoraA, "Luna" + sufijo);
        animalDe(protectoraB, "Toby" + sufijo);

        mvc.perform(get(ANIMALES).session(sesionA))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Luna" + sufijo)))
                .andExpect(content().string(not(containsString("Toby" + sufijo))))
                // La retirada es definitiva: el formulario pide confirmación (gestion.js).
                .andExpect(content().string(containsString("data-confirmar=\"¿Retirar a Luna" + sufijo)));
    }

    @Test
    @DisplayName("Edición con datos no válidos: las validaciones del DTO, en la página, y nada cambia")
    void edicionInvalida() throws Exception {
        AnimalAdopcionResponse animal = animalDe(protectoraA, "Luna");

        mvc.perform(multipart(ANIMALES + "/" + animal.getId()).session(sesionA).with(csrf())
                        .param("nombre", " ").param("especie", "Perro").param("tamanyo", "GRANDE")
                        .param("descripcion", "x".repeat(2001)).param("zonaGeografica", "Alicante"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("el nombre es obligatorio")))
                .andExpect(content().string(containsString("la descripción no puede superar los 2000 caracteres")));

        assertThat(animalAdopcionRepository.findById(animal.getId()).orElseThrow().getNombre()).isEqualTo("Luna");
    }

    @Test
    @DisplayName("Alta con foto: el animal queda DISPONIBLE, con una foto suya en ruta relativa, y sale en el catálogo")
    void altaConFoto() throws Exception {
        mvc.perform(multipart(ANIMALES).file(foto(png())).session(sesionA).with(csrf())
                        .param("nombre", "Nala" + sufijo).param("especie", "Gato").param("tamanyo", "PEQUENO")
                        .param("descripcion", "Tranquila").param("zonaGeografica", "Valencia")
                        // Lo que mande el formulario en fotoUrl no cuenta: la foto es la subida.
                        .param("fotoUrl", "https://otra.web/foto.jpg"))
                .andExpect(redirectedUrl(ANIMALES));

        AnimalAdopcionResponse creado = animalAdopcionService
                .catalogo(null, null, null, PageRequest.of(0, 100)).getContent().stream()
                .filter(a -> a.getNombre().equals("Nala" + sufijo)).findFirst().orElseThrow();
        assertThat(creado.getProtectoraId()).isEqualTo(protectoraA.getId());
        assertThat(creado.getEstado()).isEqualTo("DISPONIBLE");
        assertThat(creado.getFotoUrl()).startsWith("/fotos/");
        assertThat(fotoRepository.existsByNombreAndUsuarioId(
                creado.getFotoUrl().substring("/fotos/".length()), protectoraA.getUsuario().getId())).isTrue();
    }

    @Test
    @DisplayName("Alta sin foto y con un nombre demasiado largo: las validaciones del DTO, en la página, y nada creado")
    void altaInvalida() throws Exception {
        mvc.perform(multipart(ANIMALES).session(sesionA).with(csrf())
                        .param("nombre", "x".repeat(101)).param("especie", "Gato").param("tamanyo", "PEQUENO")
                        .param("descripcion", "Tranquila").param("zonaGeografica", "Valencia"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("la foto es obligatoria")))
                .andExpect(content().string(containsString("el nombre no puede superar los 100 caracteres")));

        assertThat(animalAdopcionRepository.findAll().stream()
                .filter(a -> a.getProtectora().getId().equals(protectoraA.getId()))).isEmpty();
    }

    @Test
    @DisplayName("Alta con un archivo que no es una imagen: el mensaje de FotoService y ni animal ni foto")
    void altaConFotoNoValida() throws Exception {
        mvc.perform(multipart(ANIMALES).file(foto("no soy una imagen".getBytes())).session(sesionA).with(csrf())
                        .param("nombre", "Nala").param("especie", "Gato").param("tamanyo", "PEQUENO")
                        .param("descripcion", "Tranquila").param("zonaGeografica", "Valencia"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("La foto debe ser una imagen JPEG o PNG")));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM foto WHERE usuario_id = ?", Long.class,
                protectoraA.getUsuario().getId())).isZero();
    }

    /** Los archivos que hay ahora en la carpeta de fotos de las pruebas. */
    private static java.util.Set<String> archivosDeFotos() throws Exception {
        java.nio.file.Path carpeta = java.nio.file.Path.of("target", "fotos-test");
        if (!java.nio.file.Files.isDirectory(carpeta)) {
            return java.util.Set.of();
        }
        try (var archivos = java.nio.file.Files.list(carpeta)) {
            return archivos.map(a -> a.getFileName().toString()).collect(java.util.stream.Collectors.toSet());
        }
    }

    private long fotosDe(Long usuarioId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM foto WHERE usuario_id = ?", Long.class, usuarioId);
    }

    private long cupoGastadoPor(Long usuarioId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(contador), 0) FROM limite_foto_diario WHERE usuario_id = ?",
                Long.class, usuarioId);
    }

    @Test
    @DisplayName("La foto se sube primero: con campos no válidos y una foto que no es imagen, el error es el de la foto")
    void laFotoSeSubeAntesDeValidar() throws Exception {
        // Validando primero con una ruta provisional, esto daría «el nombre es
        // obligatorio» sin haber mirado nunca la foto.
        mvc.perform(multipart(ANIMALES).file(foto("no soy una imagen".getBytes())).session(sesionA).with(csrf())
                        .param("nombre", " ").param("especie", "Gato").param("tamanyo", "PEQUENO")
                        .param("descripcion", "Tranquila").param("zonaGeografica", "Valencia"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("La foto debe ser una imagen JPEG o PNG")));
    }

    @Test
    @DisplayName("Alta con una foto válida y campos que no lo son: se valida con la ruta real y la foto se borra")
    void altaInvalidaBorraLaFoto() throws Exception {
        Long cuenta = protectoraA.getUsuario().getId();
        java.util.Set<String> antes = archivosDeFotos();

        mvc.perform(multipart(ANIMALES).file(foto(png())).session(sesionA).with(csrf())
                        .param("nombre", " ").param("especie", "Gato").param("tamanyo", "PEQUENO")
                        .param("descripcion", "x".repeat(2001)).param("zonaGeografica", "Valencia"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("el nombre es obligatorio")))
                .andExpect(content().string(containsString("la descripción no puede superar los 2000 caracteres")))
                .andExpect(content().string(not(containsString("la foto es obligatoria"))));

        assertThat(fotosDe(cuenta)).as("la fila de la foto").isZero();
        assertThat(cupoGastadoPor(cuenta)).as("la subida del cupo").isZero();
        assertThat(archivosDeFotos()).as("el archivo de la foto").isEqualTo(antes);
        assertThat(animalAdopcionRepository.findAll().stream()
                .filter(a -> a.getProtectora().getId().equals(protectoraA.getId()))).isEmpty();
    }

    @Test
    @DisplayName("Edición con una foto nueva y campos no válidos: la foto nueva se borra y el animal no cambia")
    void edicionInvalidaBorraLaFotoNueva() throws Exception {
        AnimalAdopcionResponse animal = animalDe(protectoraA, "Luna");
        Long cuenta = protectoraA.getUsuario().getId();
        java.util.Set<String> antes = archivosDeFotos();

        mvc.perform(multipart(ANIMALES + "/" + animal.getId()).file(foto(png())).session(sesionA).with(csrf())
                        .param("nombre", " ").param("especie", "Perro").param("tamanyo", "GRANDE")
                        .param("descripcion", "Ya creció").param("zonaGeografica", "Alicante"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("el nombre es obligatorio")));

        assertThat(fotosDe(cuenta)).as("solo la foto que ya tenía").isEqualTo(1);
        assertThat(archivosDeFotos()).isEqualTo(antes);
        AnimalAdopcion guardado = animalAdopcionRepository.findById(animal.getId()).orElseThrow();
        assertThat(guardado.getNombre()).isEqualTo("Luna");
        assertThat(guardado.getFotoUrl()).isEqualTo(animal.getFotoUrl());
    }

    @Test
    @DisplayName("Edición sin foto nueva: cambian los datos y la foto se queda")
    void edicion() throws Exception {
        AnimalAdopcionResponse animal = animalDe(protectoraA, "Luna");

        mvc.perform(get(ANIMALES + "/" + animal.getId() + "/editar").session(sesionA))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"Luna\"")));
        mvc.perform(multipart(ANIMALES + "/" + animal.getId()).session(sesionA).with(csrf())
                        .param("nombre", "Luna II").param("especie", "Perro").param("tamanyo", "GRANDE")
                        .param("descripcion", "Ya creció").param("zonaGeografica", "Alicante"))
                .andExpect(redirectedUrl(ANIMALES));

        AnimalAdopcion guardado = animalAdopcionRepository.findById(animal.getId()).orElseThrow();
        assertThat(guardado.getNombre()).isEqualTo("Luna II");
        assertThat(guardado.getTamanyo()).isEqualTo(Tamanyo.GRANDE);
        assertThat(guardado.getFotoUrl()).isEqualTo(animal.getFotoUrl());
    }

    @Test
    @DisplayName("Retirar por POST con CSRF deja el animal RETIRADO; sin token, no cambia nada")
    void retirar() throws Exception {
        AnimalAdopcionResponse animal = animalDe(protectoraA, "Luna");

        mvc.perform(post(ANIMALES + "/" + animal.getId() + "/retirar").session(sesionA))
                .andExpect(status().isForbidden());
        assertThat(animalAdopcionRepository.findById(animal.getId()).orElseThrow().getEstado())
                .isEqualTo(EstadoAnimal.DISPONIBLE);

        mvc.perform(post(ANIMALES + "/" + animal.getId() + "/retirar").session(sesionA).with(csrf()))
                .andExpect(redirectedUrl(ANIMALES));
        assertThat(animalAdopcionRepository.findById(animal.getId()).orElseThrow().getEstado())
                .isEqualTo(EstadoAnimal.RETIRADO);
    }

    @Test
    @DisplayName("Con el id de un animal de otra protectora: ni el formulario, ni guardar, ni retirar")
    void animalAjeno() throws Exception {
        AnimalAdopcionResponse deB = animalDe(protectoraB, "Toby");

        mvc.perform(get(ANIMALES + "/" + deB.getId() + "/editar").session(sesionA))
                .andExpect(status().isForbidden())
                .andExpect(content().string(not(containsString("Toby"))));
        mvc.perform(multipart(ANIMALES + "/" + deB.getId()).file(foto(png())).session(sesionA).with(csrf())
                        .param("nombre", "Robado").param("especie", "Perro").param("tamanyo", "GRANDE")
                        .param("descripcion", "x").param("zonaGeografica", "x"))
                .andExpect(status().isForbidden());
        mvc.perform(post(ANIMALES + "/" + deB.getId() + "/retirar").session(sesionA).with(csrf()))
                .andExpect(status().isForbidden());

        AnimalAdopcion guardado = animalAdopcionRepository.findById(deB.getId()).orElseThrow();
        assertThat(guardado.getNombre()).isEqualTo("Toby");
        assertThat(guardado.getEstado()).isEqualTo(EstadoAnimal.DISPONIBLE);
        // La foto que se intentó subir con el animal ajeno se deshizo con él.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM foto WHERE usuario_id = ?", Long.class,
                protectoraA.getUsuario().getId())).isZero();
    }

    @Test
    @DisplayName("Si la publicación o la edición falla después de subir la foto, la foto se deshace con ella")
    void fotoYAnimalEnUnaTransaccion() throws Exception {
        AnimalAdopcionResponse deB = animalDe(protectoraB, "Toby");
        Long cuentaA = protectoraA.getUsuario().getId();

        // Editar un animal ajeno: la foto se sube primero y el animal lo rechaza después.
        assertThatThrownBy(() -> gestionAnimalesService.actualizar(deB.getId(),
                new ActualizarAnimalRequest("Robado", "Perro", Tamanyo.GRANDE, "x", null, "x"), png(), cuentaA))
                .isInstanceOf(AnimalAjenoException.class);
        // Publicar sin protectora: igual, la foto primero.
        Long admin = crearUsuario("admin", Rol.ADMIN).getId();
        assertThatThrownBy(() -> gestionAnimalesService.publicar(
                new CrearAnimalRequest("Nala", "Gato", Tamanyo.PEQUENO, "x", null, "x"), png(), admin))
                .isInstanceOf(CuentaNoAutorizadaException.class);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM foto WHERE usuario_id = ANY(?)", Long.class,
                (Object) new Long[]{cuentaA, admin})).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM limite_foto_diario WHERE usuario_id = ANY(?) AND contador > 0",
                Long.class, (Object) new Long[]{cuentaA, admin})).isZero();
    }

    // --------------------------------------------------------- Interesados

    @Test
    @DisplayName("Interesados: el match del ciudadano lo ve la protectora del animal, no otra")
    void interesados() throws Exception {
        chatDelCiudadanoCon(animalDe(protectoraA, "Luna"));

        mvc.perform(get("/gestion/protectora/interesados").session(sesionA))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(ciudadano.getNombre())));
        mvc.perform(get("/gestion/protectora/interesados").session(sesionB))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(ciudadano.getNombre()))));
    }

    // ---------------------------------------------------------------- Chat

    @Test
    @DisplayName("Chat: la protectora lo abre, escribe con CSRF y el ciudadano tiene el mensaje en su histórico")
    void chat() throws Exception {
        Long chatId = chatDelCiudadanoCon(animalDe(protectoraA, "Luna"));

        mvc.perform(get("/gestion/protectora/chats").session(sesionA))
                .andExpect(content().string(containsString(ciudadano.getNombre())));
        mvc.perform(get("/gestion/protectora/chats/" + chatId).session(sesionA))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-chat=\"" + chatId + "\"")));

        mvc.perform(post("/gestion/api/chats/" + chatId + "/mensajes").session(sesionA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"contenido\":\"Sin token\"}"))
                .andExpect(status().isForbidden());

        String enviado = mvc.perform(post("/gestion/api/chats/" + chatId + "/mensajes").session(sesionA).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"contenido\":\"  Hola, ¿cuándo vienes?  \"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contenido").value("Hola, ¿cuándo vienes?"))
                .andReturn().getResponse().getContentAsString();
        int id = JsonPath.read(enviado, "$.id");

        assertThat(chatService.historico(chatId, ciudadano.getId(), PageRequest.of(0, 10)).getContent())
                .anyMatch(m -> m.getId() == id && m.getEmisor().getId().equals(protectoraA.getUsuario().getId()));

        mvc.perform(get("/gestion/api/chats/" + chatId + "/mensajes?desde=0").session(sesionA))
                .andExpect(jsonPath("$[0].id").value(id));
        mvc.perform(get("/gestion/api/chats/" + chatId + "/mensajes?desde=" + id).session(sesionA))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("La página del chat pinta los mensajes en orden de lectura, y arranca la consulta desde el último")
    void chatEnOrden() throws Exception {
        Long chatId = chatDelCiudadanoCon(animalDe(protectoraA, "Luna"));
        Long primero = mensajeService.enviar(chatId, ciudadano.getId(), new EnviarMensajeRequest("Primero " + sufijo)).getId();
        Long segundo = mensajeService.enviar(chatId, protectoraA.getUsuario().getId(),
                new EnviarMensajeRequest("Segundo " + sufijo)).getId();

        String pagina = mvc.perform(get("/gestion/protectora/chats/" + chatId).session(sesionA))
                .andReturn().getResponse().getContentAsString();
        assertThat(pagina.indexOf("Primero " + sufijo)).isPositive().isLessThan(pagina.indexOf("Segundo " + sufijo));
        assertThat(pagina).contains("data-ultimo=\"" + segundo + "\"").contains("data-id=\"" + primero + "\"");
    }

    @Test
    @DisplayName("Con el id del chat de otra protectora: ni la página, ni los mensajes, ni escribir")
    void chatAjeno() throws Exception {
        Long chatDeA = chatDelCiudadanoCon(animalDe(protectoraA, "Luna"));

        mvc.perform(get("/gestion/protectora/chats/" + chatDeA).session(sesionB)).andExpect(status().isForbidden());
        mvc.perform(get("/gestion/api/chats/" + chatDeA + "/mensajes").session(sesionB))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.codigo").value("CHAT_AJENO"));
        mvc.perform(post("/gestion/api/chats/" + chatDeA + "/mensajes").session(sesionB).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"contenido\":\"Intruso\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/gestion/api/chats/" + chatDeA + "/leidos").session(sesionB).with(csrf()))
                .andExpect(status().isForbidden());

        List<?> mensajes = chatService.historico(chatDeA, ciudadano.getId(), PageRequest.of(0, 10)).getContent();
        assertThat(mensajes).isEmpty();
    }
}
