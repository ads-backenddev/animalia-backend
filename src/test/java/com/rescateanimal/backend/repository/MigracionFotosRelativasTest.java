package com.rescateanimal.backend.repository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V20 contra PostgreSQL: sus propias sentencias, leídas del archivo de la
 * migración, sobre una tabla temporal con los casos que importan. Flyway ya la
 * aplicó a la base de desarrollo al arrancar, donde no había ninguna foto
 * propia que convertir: esto es lo que demuestra que convierte bien las que
 * habrá en otra base, y que no toca las demás.
 */
@ActiveProfiles("test")
@SpringBootTest
class MigracionFotosRelativasTest {

    private static final String NOMBRE = "3f1c2a9e-0b7d-4c55-9a8e-6d2f1b0c7e4a.jpg";
    private static final Pattern UPDATE = Pattern.compile("UPDATE (\\w+)\\s+SET[^;]+;");

    @Autowired
    private DataSource dataSource;

    @Test
    @DisplayName("Actualiza las cuatro tablas con foto_url, y ninguna más")
    void lasCuatroTablas() throws Exception {
        List<String> tablas = new ArrayList<>();
        Matcher sentencia = UPDATE.matcher(migracion());
        while (sentencia.find()) {
            tablas.add(sentencia.group(1));
        }
        assertThat(tablas).containsExactly("usuario", "alerta", "avistamiento", "animal_adopcion");
    }

    @Test
    @DisplayName("Quita la base de las fotos propias, sea cual sea, y deja las externas y las ya relativas")
    void convierteSoloLasPropias() throws Exception {
        Map<String, String> casos = new LinkedHashMap<>();
        casos.put("http://localhost:8080/fotos/" + NOMBRE, "/fotos/" + NOMBRE);
        casos.put("https://animalia-production.up.railway.app/fotos/" + NOMBRE, "/fotos/" + NOMBRE);
        casos.put("http://10.0.2.2:8080/fotos/" + "0b7d3f1c-2a9e-4c55-9a8e-6d2f1b0c7e4a.png",
                "/fotos/0b7d3f1c-2a9e-4c55-9a8e-6d2f1b0c7e4a.png");
        casos.put("/fotos/" + NOMBRE, "/fotos/" + NOMBRE);
        casos.put("https://cdn.test/luna.jpg", "https://cdn.test/luna.jpg");
        casos.put("https://example.test/fotos/perro.jpg", "https://example.test/fotos/perro.jpg");
        casos.put("https://otro.test/fotos/" + NOMBRE.toUpperCase(), "https://otro.test/fotos/" + NOMBRE.toUpperCase());
        casos.put("https://otro.test/fotos/" + NOMBRE + "?x=1", "https://otro.test/fotos/" + NOMBRE + "?x=1");

        try (Connection conexion = dataSource.getConnection(); Statement sql = conexion.createStatement()) {
            sql.execute("CREATE TEMP TABLE prueba_v20 (id serial, foto_url varchar(500))");
            try (PreparedStatement insertar = conexion.prepareStatement("INSERT INTO prueba_v20 (foto_url) VALUES (?)")) {
                for (String antes : casos.keySet()) {
                    insertar.setString(1, antes);
                    insertar.executeUpdate();
                }
                insertar.setString(1, null);
                insertar.executeUpdate();
            }

            Matcher sentencia = UPDATE.matcher(migracion());
            while (sentencia.find()) {
                sql.executeUpdate(sentencia.group().replaceFirst("UPDATE \\w+", "UPDATE prueba_v20"));
            }

            List<String> despues = new ArrayList<>();
            try (ResultSet filas = sql.executeQuery("SELECT foto_url FROM prueba_v20 ORDER BY id")) {
                while (filas.next()) {
                    despues.add(filas.getString(1));
                }
            }
            List<String> esperado = new ArrayList<>(casos.values());
            esperado.add(null);
            assertThat(despues).containsExactlyElementsOf(esperado);
            sql.execute("DROP TABLE prueba_v20");
        }
    }

    private static String migracion() throws Exception {
        return new ClassPathResource("db/migration/V20__fotos_ruta_relativa.sql")
                .getContentAsString(StandardCharsets.UTF_8);
    }
}
