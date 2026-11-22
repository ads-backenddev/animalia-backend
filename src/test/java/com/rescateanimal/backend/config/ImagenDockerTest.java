package com.rescateanimal.backend.config;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La imagen de producción frente a Java4Shell (CVE-2026-114938): la JVM arranca
 * siempre sin el intrínseco Base64 de HotSpot, y la base es una versión de Java
 * corregida. Lee el Dockerfile y docker-entrypoint.sh como están, sin construir
 * nada; que la bandera llega de verdad al proceso se comprobó con jcmd sobre la
 * imagen construida (informe ENS, gestión de vulnerabilidades).
 */
class ImagenDockerTest {

    static final String BANDERA = "-XX:-UseBASE64Intrinsics";

    /** La primera versión de Java 17 corregida: 17.0.21.1. */
    static final int[] CORREGIDA = {17, 0, 21, 1};

    private static final Pattern BASE = Pattern.compile(
            "^FROM\\s+eclipse-temurin:(\\d+)\\.(\\d+)\\.(\\d+)(?:\\.(\\d+))?_(\\d+)-jre\\S*\\s*$");

    @Test
    @DisplayName("El Dockerfile fija la bandera para toda JVM del contenedor (JAVA_TOOL_OPTIONS)")
    void banderaEnElDockerfile() throws Exception {
        assertThat(lineas("Dockerfile"))
                .anyMatch(linea -> linea.startsWith("ENV JAVA_TOOL_OPTIONS=") && linea.contains(BANDERA));
    }

    @Test
    @DisplayName("Cada arranque de java en docker-entrypoint.sh lleva la bandera, y hay al menos uno")
    void banderaEnCadaArranque() throws Exception {
        List<String> arranques = lineas("docker-entrypoint.sh").stream()
                .map(String::strip)
                .filter(linea -> !linea.startsWith("#"))
                .filter(linea -> linea.matches(".*\\bjava\\s.*"))
                .toList();

        assertThat(arranques).isNotEmpty().allMatch(linea -> linea.contains("java " + BANDERA + " "));
    }

    /*
     * PENDIENTE de la imagen corregida. A 19-11-2026 Adoptium ha publicado
     * Temurin 17.0.21.1+2 como binario, pero Docker Hub no tiene todavía ninguna
     * etiqueta eclipse-temurin 17.0.21.1, y el Dockerfile sigue en la etiqueta
     * móvil 17-jre-alpine (hoy, 17.0.21+9, afectada). Con esta prueba activa la
     * suite estaría en rojo hasta entonces; se activa en el mismo commit que fije
     * la etiqueta exacta (17.0.21.1_2-jre-alpine o la que exista).
     */
    @Test
    @Disabled("Pendiente: no hay imagen eclipse-temurin 17.0.21.1 en Docker Hub (19-11-2026)")
    @DisplayName("La base de ejecución es eclipse-temurin con una etiqueta exacta, 17.0.21.1 o posterior")
    void baseCorregida() throws Exception {
        List<String> bases = lineas("Dockerfile").stream().filter(l -> l.startsWith("FROM eclipse-temurin:")).toList();
        assertThat(bases).as("una sola base de ejecución").hasSize(1);
        Matcher etiqueta = BASE.matcher(bases.get(0));
        assertThat(etiqueta.matches()).as("etiqueta exacta con build: " + bases.get(0)).isTrue();

        int[] version = {numero(etiqueta.group(1)), numero(etiqueta.group(2)), numero(etiqueta.group(3)),
                etiqueta.group(4) == null ? 0 : numero(etiqueta.group(4))};
        assertThat(Arrays.compare(version, CORREGIDA)).as(bases.get(0)).isGreaterThanOrEqualTo(0);
    }

    @Test
    @DisplayName("La comprobación de versión distingue lo afectado de lo corregido")
    void comparacionDeVersiones() {
        assertThat(BASE.matcher("FROM eclipse-temurin:17.0.21.1_2-jre-alpine").matches()).isTrue();
        assertThat(BASE.matcher("FROM eclipse-temurin:17-jre-alpine").matches()).as("etiqueta móvil").isFalse();
        assertThat(Arrays.compare(new int[]{17, 0, 21, 0}, CORREGIDA)).isNegative();
        assertThat(Arrays.compare(new int[]{17, 0, 21, 1}, CORREGIDA)).isZero();
        assertThat(Arrays.compare(new int[]{17, 0, 22, 0}, CORREGIDA)).isPositive();
    }

    private static int numero(String s) {
        return Integer.parseInt(s);
    }

    private static List<String> lineas(String archivo) throws Exception {
        return Files.readAllLines(Path.of(archivo), StandardCharsets.UTF_8);
    }
}
