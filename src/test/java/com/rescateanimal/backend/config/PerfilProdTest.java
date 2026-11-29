package com.rescateanimal.backend.config;

import com.rescateanimal.backend.service.EmailSender;
import com.rescateanimal.backend.service.EmailService;
import com.rescateanimal.backend.service.ResendEmailSender;
import com.rescateanimal.backend.service.SmtpEmailSender;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.Environment;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lo que de verdad carga el perfil prod, leído de application.properties y
 * application-prod.properties como al arrancar, sin base de datos ni red: el
 * pool se construye pero no conecta, y el correo no envía nada.
 *
 * Comprueba lo que el bloque de cierre puso en el perfil —sin el Detail de
 * PostgreSQL en el log (C6), TLS hasta la base de datos (D4), la estrategia
 * native de cabeceras (C1) y la comprobación de arranque de las variables de
 * correo y de la base del enlace—, que ningún log escribe la query string del
 * enlace, y que el Dockerfile arranca con ese perfil.
 */
class PerfilProdTest {

    private static final String CLAVE = "re_clave_de_prueba_0123456789abcdef";

    /**
     * Las dos variables de correo que el perfil exige. Cada prueba pone las que
     * necesita: así la que falta, falta de verdad, y no llega vacía.
     */
    private static final String[] CORREO = {"RESEND_API_KEY=" + CLAVE, "MAIL_FROM=Animalia <avisos@animalia.test>"};

    /** La base del enlace del correo, que el perfil también exige. Igual: cada prueba la pone si la necesita. */
    private static final String ENLACE = "APP_URL_PUBLICA=https://animalia.test";

    /**
     * El perfil prod con lo mínimo para construir el pool —valores de prueba:
     * con ellos no se conecta a nada—, el correo de los dos perfiles, para ver
     * cuál se queda, y EmailService, que compone el enlace.
     */
    private final ApplicationContextRunner prod = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
            .withUserConfiguration(ResendEmailSender.class, SmtpEmailSender.class, EmailService.class)
            .withPropertyValues(
                    "spring.profiles.active=prod",
                    "DB_URL=jdbc:postgresql://localhost:1/prueba",
                    "DB_USER=prueba",
                    "DB_PASSWORD=prueba");

    @Test
    @DisplayName("El pool de prod lleva logServerErrorDetail=false (C6) y sslmode=require (D4)")
    void propiedadesDelDriver() {
        prod.withPropertyValues(CORREO).withPropertyValues(ENLACE).run(contexto -> {
            assertThat(contexto).hasNotFailed();
            HikariDataSource pool = contexto.getBean(HikariDataSource.class);
            assertThat(pool.getDataSourceProperties().getProperty("logServerErrorDetail")).isEqualTo("false");
            assertThat(pool.getDataSourceProperties().getProperty("sslmode")).isEqualTo("require");
        });
    }

    @Test
    @DisplayName("Prod usa la estrategia native de cabeceras, la que no se deja falsificar la IP (C1)")
    void estrategiaDeCabeceras() {
        prod.withPropertyValues(CORREO).withPropertyValues(ENLACE).run(contexto -> assertThat(
                contexto.getEnvironment().getProperty("server.forward-headers-strategy")).isEqualTo("native"));
    }

    @Test
    @DisplayName("En prod la cookie de sesión del panel de gestión es Secure, además de HttpOnly, Lax y solo /gestion")
    void cookieDelPanelSegura() {
        prod.withPropertyValues(CORREO).withPropertyValues(ENLACE).run(contexto -> {
            var entorno = contexto.getEnvironment();
            assertThat(entorno.getProperty("server.servlet.session.cookie.secure")).isEqualTo("true");
            assertThat(entorno.getProperty("server.servlet.session.cookie.http-only")).isEqualTo("true");
            assertThat(entorno.getProperty("server.servlet.session.cookie.same-site")).isEqualTo("lax");
            assertThat(entorno.getProperty("server.servlet.session.cookie.path")).isEqualTo("/gestion");
            assertThat(entorno.getProperty("server.servlet.session.timeout")).isEqualTo("30m");
        });
    }

    /*
     * El enlace del correo lleva el token en la query string. Lo escribirían el
     * log de accesos de Tomcat con su patrón por defecto (%r, la primera línea de
     * la petición) y los DEBUG de DispatcherServlet y de FilterChainProxy, que
     * citan la dirección con la query. Prod no tiene ninguno de los tres.
     */
    @Test
    @DisplayName("Prod no escribe la query string en ningún log: sin log de accesos y sin DEBUG en los loggers que la citan")
    void sinQueryStringEnLosLogs() {
        prod.withPropertyValues(CORREO).withPropertyValues(ENLACE).run(contexto -> {
            Environment entorno = contexto.getEnvironment();
            assertThat(entorno.getProperty("server.tomcat.accesslog.enabled", Boolean.class, false)).isFalse();
            assertThat(entorno.getProperty("logging.level.root")).isEqualTo("WARN");
            // debug=true o trace=true suben a DEBUG o TRACE los loggers del núcleo de
            // Spring Boot, el servidor web incluido, sin tocar logging.level.
            assertThat(entorno.getProperty("debug", Boolean.class, false)).as("debug").isFalse();
            assertThat(entorno.getProperty("trace", Boolean.class, false)).as("trace").isFalse();
            assertThat(entorno.getProperty("logging.level.web")).as("grupo web").isNull();
            for (String logger : List.of("org", "org.springframework", "org.springframework.web",
                    "org.springframework.web.servlet", "org.springframework.security", "org.apache",
                    "org.apache.catalina", "org.apache.coyote", "org.apache.tomcat")) {
                assertThat(entorno.getProperty("logging.level." + logger)).as(logger).isNull();
            }
        });
    }

    @Test
    @DisplayName("Con las dos variables de correo, prod arranca con ResendEmailSender y sin SMTP")
    void correoPorResend() {
        prod.withPropertyValues(CORREO).withPropertyValues(ENLACE).run(contexto -> {
            assertThat(contexto).hasNotFailed();
            assertThat(contexto).hasSingleBean(EmailSender.class);
            assertThat(contexto.getBean(EmailSender.class)).isInstanceOf(ResendEmailSender.class);
        });
    }

    @Test
    @DisplayName("Sin RESEND_API_KEY —la variable no existe— prod no arranca, y el mensaje la nombra")
    void sinClaveNoArranca() {
        prod.withPropertyValues(CORREO[1], ENLACE).run(contexto -> assertThat(contexto).hasFailed()
                .getFailure().rootCause().hasMessageContaining("RESEND_API_KEY"));
    }

    @Test
    @DisplayName("Sin MAIL_FROM tampoco, y el mensaje no enseña la clave que sí estaba")
    void sinRemitenteNoArranca() {
        prod.withPropertyValues(CORREO[0], ENLACE).run(contexto -> assertThat(contexto).hasFailed()
                .getFailure().rootCause().hasMessageContaining("MAIL_FROM").hasMessageNotContaining(CLAVE));
    }

    @Test
    @DisplayName("El enlace del correo sale de APP_URL_PUBLICA, con la ruta fija de la página")
    void enlaceConLaBasePublica() {
        prod.withPropertyValues(CORREO).withPropertyValues(ENLACE).run(contexto -> {
            assertThat(contexto).hasNotFailed();
            assertThat(ReflectionTestUtils.getField(contexto.getBean(EmailService.class), "urlRestablecer"))
                    .isEqualTo("https://animalia.test/restablecer-password");
        });
    }

    @Test
    @DisplayName("Sin APP_URL_PUBLICA —la variable no existe— prod no arranca, y el mensaje la nombra")
    void sinBaseDelEnlaceNoArranca() {
        prod.withPropertyValues(CORREO).run(contexto -> assertThat(contexto).hasFailed()
                .getFailure().rootCause().hasMessageContaining("APP_URL_PUBLICA"));
    }

    @Test
    @DisplayName("Con APP_URL_PUBLICA en http tampoco, y el mensaje no enseña su valor")
    void baseDelEnlaceHttpNoArranca() {
        prod.withPropertyValues(CORREO).withPropertyValues("APP_URL_PUBLICA=http://enlace-sin-cifrar.test")
                .run(contexto -> assertThat(contexto).hasFailed().getFailure().rootCause()
                        .hasMessageContaining("APP_URL_PUBLICA").hasMessageContaining("https://")
                        .hasMessageNotContaining("enlace-sin-cifrar"));
    }

    @Test
    @DisplayName("Las fotos no tienen base pública: su URL es /fotos/<nombre>")
    void fotosSinBasePublica() {
        prod.withPropertyValues(CORREO).withPropertyValues(ENLACE).run(contexto -> {
            Environment entorno = contexto.getEnvironment();
            assertThat(entorno.containsProperty("app.fotos.url-publica")).isFalse();
            assertThat(entorno.containsProperty("app.fotos.exigir-https")).isFalse();
        });
    }

    @Test
    @DisplayName("El Dockerfile arranca la imagen con el perfil prod")
    void dockerfileConPerfilProd() throws Exception {
        assertThat(Files.readAllLines(Path.of("Dockerfile"), StandardCharsets.UTF_8))
                .contains("ENV SPRING_PROFILES_ACTIVE=prod");
    }
}
