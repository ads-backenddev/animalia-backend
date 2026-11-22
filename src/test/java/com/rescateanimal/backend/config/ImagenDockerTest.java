package com.rescateanimal.backend.config;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La imagen de producción frente a Java4Shell (CVE-2026-114938): la JVM arranca
 * siempre sin el intrínseco Base64 de HotSpot, y la base es una versión de Java
 * corregida.
 *
 * Lee el Dockerfile y docker-entrypoint.sh como están, sin construir nada. Son
 * comprobaciones de texto, así que cada una está en una función que se prueba
 * también con entradas inventadas, para saber que caería si el texto fuera
 * otro. Que la bandera llega de verdad al proceso se comprobó sobre la imagen
 * construida, con jcmd lanzado desde un contenedor JDK aparte (la imagen es un
 * JRE): informe ENS, gestión de vulnerabilidades.
 */
class ImagenDockerTest {

    static final String BANDERA = "-XX:-UseBASE64Intrinsics";

    /** La primera versión de Java 17 corregida: 17.0.21.1. */
    static final int[] CORREGIDA = {17, 0, 21, 1};

    private static final Pattern FROM = Pattern.compile("(?i)^\\s*FROM\\s+(?:--\\S+\\s+)*(\\S+)(?:\\s+AS\\s+\\S+)?\\s*$");
    private static final Pattern TEMURIN = Pattern.compile(
            "^eclipse-temurin:(\\d+)\\.(\\d+)\\.(\\d+)(?:\\.(\\d+))?_(\\d+)-jre(?:-\\S+)?$");
    private static final Pattern TOOL_OPTIONS = Pattern.compile("^\\s*ENV\\s+.*\\bJAVA_TOOL_OPTIONS[=\\s]\"?([^\"]*)\"?\\s*$");
    private static final Pattern ARRANQUE = Pattern.compile(
            "^exec\\s+(?:su-exec\\s+\\S+\\s+)?java\\s+(?:\\S+\\s+)*?" + Pattern.quote(BANDERA) + "\\s+(?:\\S+\\s+)*?-jar\\s.*$");

    // -----------------------------------------------------------------------
    // Contra los ficheros de verdad
    // -----------------------------------------------------------------------

    @Test
    @DisplayName("La última etapa del Dockerfile fija JAVA_TOOL_OPTIONS con la bandera")
    void banderaEnElDockerfile() throws Exception {
        assertThat(toolOptionsDeLaImagenFinal(lineas("Dockerfile"))).hasValueSatisfying(
                valor -> assertThat(valor.split("\\s+")).contains(BANDERA).doesNotContain("-XX:+UseBASE64Intrinsics"));
    }

    @Test
    @DisplayName("Los dos arranques de docker-entrypoint.sh llevan la bandera, y ninguno la vuelve a activar")
    void banderaEnCadaArranque() throws Exception {
        assertThat(arranquesSinBandera(lineas("docker-entrypoint.sh"))).isEmpty();
        assertThat(execs(lineas("docker-entrypoint.sh"))).as("root y no root").hasSize(2);
    }

    @Test
    @DisplayName("El entrypoint se niega a arrancar si _JAVA_OPTIONS toca la bandera, antes de cualquier exec")
    void rechazaJavaOptions() throws Exception {
        String entrada = String.join("\n", lineas("docker-entrypoint.sh"));
        assertThat(entrada).contains("case \"${_JAVA_OPTIONS:-}\" in").contains("*UseBASE64Intrinsics*)");
        assertThat(entrada.indexOf("case \"${_JAVA_OPTIONS:-}\" in")).isLessThan(entrada.indexOf("\n    exec "));
    }

    /*
     * PENDIENTE de la imagen corregida. Adoptium publicó Temurin 17.0.21.1+2 como
     * binario el 18-11-2026, pero en la última comprobación (22-11-2026) Docker
     * Hub no tenía ninguna etiqueta eclipse-temurin 17.0.21.1, y el Dockerfile
     * sigue en la móvil 17-jre-alpine (17.0.21+9, afectada). Activa, la suite
     * estaría en rojo; se activa en el mismo commit que fije la etiqueta exacta.
     * Para repetir la comprobación:
     *   https://hub.docker.com/v2/repositories/library/eclipse-temurin/tags?name=17.0.21.1
     */
    @Test
    @Disabled("Pendiente: no hay imagen eclipse-temurin 17.0.21.1 en Docker Hub (última comprobación: 22-11-2026)")
    @DisplayName("La base de ejecución es eclipse-temurin con una etiqueta exacta, 17.0.21.1 o posterior")
    void baseCorregida() throws Exception {
        assertThat(baseDeLaImagenFinal(lineas("Dockerfile"))).hasValueSatisfying(
                base -> assertThat(esCorregida(base)).as(base).isTrue());
    }

    // -----------------------------------------------------------------------
    // Las mismas comprobaciones, contra entradas inventadas
    // -----------------------------------------------------------------------

    @Test
    @DisplayName("esCorregida, con etiquetas reales de Docker Hub")
    void etiquetasReales() {
        assertThat(esCorregida("eclipse-temurin:17.0.21.1_2-jre-alpine")).isTrue();
        assertThat(esCorregida("eclipse-temurin:17.0.22_7-jre-alpine-3.24")).isTrue();
        assertThat(esCorregida("eclipse-temurin:17.0.21_9-jre-alpine-3.22")).as("17.0.21, afectada").isFalse();
        assertThat(esCorregida("eclipse-temurin:17.0.20.1_1-jre")).isFalse();
        assertThat(esCorregida("eclipse-temurin:17-jre-alpine")).as("etiqueta móvil").isFalse();
        assertThat(esCorregida("eclipse-temurin:17.0.21.1_2-jdk-alpine")).as("JDK, no JRE").isFalse();
        assertThat(esCorregida("eclipse-temurin:21.0.13.1_2-jre-alpine")).as("otra línea principal").isFalse();
    }

    @Test
    @DisplayName("La base es la de la última etapa, con AS y --platform incluidos")
    void ultimaEtapa() {
        List<String> dockerfile = List.of(
                "FROM maven:3.9-eclipse-temurin-17 AS build",
                "ENV JAVA_TOOL_OPTIONS=\"-XX:-UseBASE64Intrinsics\"",
                "FROM --platform=linux/amd64 eclipse-temurin:17.0.21.1_2-jre-alpine AS ejecucion");
        assertThat(baseDeLaImagenFinal(dockerfile)).contains("eclipse-temurin:17.0.21.1_2-jre-alpine");
        assertThat(toolOptionsDeLaImagenFinal(dockerfile)).as("la de la etapa de compilación no vale").isEmpty();
    }

    @Test
    @DisplayName("JAVA_TOOL_OPTIONS: cuenta la última asignación de la etapa final")
    void ultimaAsignacion() {
        assertThat(toolOptionsDeLaImagenFinal(List.of(
                "FROM eclipse-temurin:17-jre-alpine",
                "ENV JAVA_TOOL_OPTIONS=\"-XX:-UseBASE64Intrinsics\"",
                "ENV JAVA_TOOL_OPTIONS=\"\""))).contains("");
        assertThat(toolOptionsDeLaImagenFinal(List.of(
                "FROM eclipse-temurin:17-jre-alpine",
                "ENV JAVA_TOOL_OPTIONS \"-Xmx256m -XX:-UseBASE64Intrinsics\""))).contains("-Xmx256m -XX:-UseBASE64Intrinsics");
    }

    @Test
    @DisplayName("Un arranque sin la bandera, con ella tras -jar o que la vuelve a activar, se detecta")
    void arranquesInventados() {
        assertThat(arranquesSinBandera(List.of(
                "exec su-exec spring java -XX:-UseBASE64Intrinsics -jar /app/app.jar \"$@\"",
                "exec java -Xmx256m -XX:-UseBASE64Intrinsics -jar /app/app.jar"))).isEmpty();

        assertThat(arranquesSinBandera(List.of("exec java -jar /app/app.jar"))).hasSize(1);
        assertThat(arranquesSinBandera(List.of("exec \"$JAVA\" -jar /app/app.jar"))).hasSize(1);
        assertThat(arranquesSinBandera(List.of("exec java -jar /app/app.jar -XX:-UseBASE64Intrinsics"))).hasSize(1);
        assertThat(arranquesSinBandera(List.of(
                "exec java -XX:-UseBASE64Intrinsics -XX:+UseBASE64Intrinsics -jar /app/app.jar"))).hasSize(1);
        assertThat(arranquesSinBandera(List.of("    # exec java -jar comentado"))).isEmpty();
    }

    // -----------------------------------------------------------------------
    // Las comprobaciones
    // -----------------------------------------------------------------------

    /** Si la base es eclipse-temurin 17, JRE, con etiqueta exacta y 17.0.21.1 o posterior. */
    static boolean esCorregida(String base) {
        Matcher etiqueta = TEMURIN.matcher(base);
        if (!etiqueta.matches() || Integer.parseInt(etiqueta.group(1)) != CORREGIDA[0]) {
            return false;
        }
        int[] version = {Integer.parseInt(etiqueta.group(1)), Integer.parseInt(etiqueta.group(2)),
                Integer.parseInt(etiqueta.group(3)), etiqueta.group(4) == null ? 0 : Integer.parseInt(etiqueta.group(4))};
        return Arrays.compare(version, CORREGIDA) >= 0;
    }

    static Optional<String> baseDeLaImagenFinal(List<String> dockerfile) {
        Optional<String> base = Optional.empty();
        for (String linea : dockerfile) {
            Matcher from = FROM.matcher(linea);
            if (from.matches()) {
                base = Optional.of(from.group(1));
            }
        }
        return base;
    }

    /** El valor de la última JAVA_TOOL_OPTIONS después de la última FROM. */
    static Optional<String> toolOptionsDeLaImagenFinal(List<String> dockerfile) {
        Optional<String> valor = Optional.empty();
        for (String linea : dockerfile) {
            if (FROM.matcher(linea).matches()) {
                valor = Optional.empty();
                continue;
            }
            Matcher env = TOOL_OPTIONS.matcher(linea);
            if (env.matches()) {
                valor = Optional.of(env.group(1).strip());
            }
        }
        return valor;
    }

    static List<String> execs(List<String> script) {
        return script.stream().map(String::strip).filter(linea -> linea.startsWith("exec ")).toList();
    }

    /** Los exec que no arrancan java con la bandera antes de -jar, o que la vuelven a activar. */
    static List<String> arranquesSinBandera(List<String> script) {
        List<String> malos = new ArrayList<>();
        for (String linea : execs(script)) {
            if (!ARRANQUE.matcher(linea).matches() || linea.contains("-XX:+UseBASE64Intrinsics")) {
                malos.add(linea);
            }
        }
        return malos;
    }

    private static List<String> lineas(String archivo) throws Exception {
        return Files.readAllLines(Path.of(archivo), StandardCharsets.UTF_8);
    }
}
