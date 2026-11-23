package com.rescateanimal.backend.config;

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
 * La imagen de producción frente a Java4Shell (CVE-2026-114938): la base es
 * Amazon Corretto 17.0.21.1.2 o posterior, fijada por digest y la misma en las
 * dos etapas, y la JVM arranca siempre sin el intrínseco Base64 de HotSpot.
 *
 * Lee el Dockerfile y docker-entrypoint.sh como están, sin construir nada. Son
 * comprobaciones de texto, así que cada una está en una función que se prueba
 * también con entradas inventadas, para saber que caería si el texto fuera
 * otro. Lo que el texto no puede decir —qué versión de Java hay detrás de un
 * digest— lo comprueba el propio Dockerfile al construir (JAVA_MINIMA), y se
 * verificó sobre la imagen construida con java -version y jcmd: informe ENS,
 * gestión de vulnerabilidades.
 */
class ImagenDockerTest {

    static final String BANDERA = "-XX:-UseBASE64Intrinsics";

    /** La primera versión de Corretto 17 corregida: 17.0.21.1.2. */
    static final int[] CORREGIDA = {17, 0, 21, 1, 2};

    private static final Pattern FROM = Pattern.compile("(?i)^\\s*FROM\\s+(?:--\\S+\\s+)*(\\S+)(?:\\s+AS\\s+\\S+)?\\s*$");
    private static final Pattern CORRETTO = Pattern.compile(
            "^amazoncorretto:17(?:\\.\\d+)*-alpine\\d+(?:\\.\\d+)*@sha256:[0-9a-f]{64}$");
    private static final Pattern JAVA_MINIMA = Pattern.compile("^ARG\\s+JAVA_MINIMA=(\\d+(?:\\.\\d+)*)\\s*$");
    private static final String COMPROBACION = "sort -V | head -n1)\" = \"$JAVA_MINIMA\" ]";
    private static final Pattern TOOL_OPTIONS = Pattern.compile("^\\s*ENV\\s+.*\\bJAVA_TOOL_OPTIONS[=\\s]\"?([^\"]*)\"?\\s*$");
    private static final Pattern ARRANQUE = Pattern.compile(
            "^exec\\s+(?:su-exec\\s+\\S+\\s+)?java\\s+(?:\\S+\\s+)*?" + Pattern.quote(BANDERA) + "\\s+(?:\\S+\\s+)*?-jar\\s.*$");

    // -----------------------------------------------------------------------
    // Contra los ficheros de verdad
    // -----------------------------------------------------------------------

    @Test
    @DisplayName("Las dos etapas usan la misma base: Amazon Corretto 17 en Alpine, fijada por digest")
    void baseCorretto() throws Exception {
        List<String> bases = bases(lineas("Dockerfile"));

        assertThat(bases).as("compilación y ejecución").hasSize(2).allMatch(ImagenDockerTest::esCorrettoFijada);
        assertThat(bases.get(0)).as("el mismo JDK en las dos").isEqualTo(bases.get(1));
    }

    @Test
    @DisplayName("JAVA_MINIMA es 17.0.21.1.2 o posterior, y cada etapa la comprueba al construir")
    void versionMinimaComprobada() throws Exception {
        List<String> dockerfile = lineas("Dockerfile");

        assertThat(javaMinima(dockerfile)).hasValueSatisfying(
                minima -> assertThat(esCorregida(minima)).as(minima).isTrue());
        assertThat(etapasSinComprobacion(dockerfile)).isEmpty();
    }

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

    // -----------------------------------------------------------------------
    // Las mismas comprobaciones, contra entradas inventadas
    // -----------------------------------------------------------------------

    @Test
    @DisplayName("esCorrettoFijada, con referencias reales de Docker Hub")
    void referenciasReales() {
        String digest = "@sha256:45f029c659c0205534dee537231ba394daaea0b14ecbad59b55af9135a2c5211";
        assertThat(esCorrettoFijada("amazoncorretto:17.0.21-alpine3.24" + digest)).isTrue();
        assertThat(esCorrettoFijada("amazoncorretto:17-alpine3.22" + digest)).isTrue();
        assertThat(esCorrettoFijada("amazoncorretto:17.0.21-alpine3.24")).as("sin digest").isFalse();
        assertThat(esCorrettoFijada("amazoncorretto:17.0.21-al2023" + digest)).as("no es Alpine").isFalse();
        assertThat(esCorrettoFijada("amazoncorretto:21-alpine3.24" + digest)).as("otra línea principal").isFalse();
        assertThat(esCorrettoFijada("eclipse-temurin:17-jre-alpine")).isFalse();
        assertThat(esCorrettoFijada("maven:3.9-amazoncorretto-17-alpine" + digest)).isFalse();
    }

    @Test
    @DisplayName("esCorregida compara la versión de Corretto número a número")
    void versionesDeCorretto() {
        assertThat(esCorregida("17.0.21.1.2")).isTrue();
        assertThat(esCorregida("17.0.21.1.10")).isTrue();
        assertThat(esCorregida("17.0.22.7.1")).isTrue();
        assertThat(esCorregida("17.0.21.1.1")).isFalse();
        assertThat(esCorregida("17.0.21")).as("la afectada").isFalse();
        assertThat(esCorregida("17.0.20.12.1")).as("la de maven:3.9-amazoncorretto-17").isFalse();
        assertThat(esCorregida("21.0.13.1.2")).as("otra línea principal").isFalse();
    }

    @Test
    @DisplayName("La comprobación de versión tiene que estar en cada etapa, y JAVA_MINIMA declarada")
    void etapasInventadas() {
        String digest = "@sha256:" + "a".repeat(64);
        List<String> dockerfile = List.of(
                "ARG JAVA_MINIMA=17.0.21.1",
                "FROM amazoncorretto:17-alpine3.24" + digest + " AS build",
                "RUN v=1 && [ \"$(printf x | sort -V | head -n1)\" = \"$JAVA_MINIMA\" ] || exit 1",
                "FROM amazoncorretto:17-alpine3.24" + digest);
        assertThat(etapasSinComprobacion(dockerfile)).containsExactly("amazoncorretto:17-alpine3.24" + digest);
        assertThat(javaMinima(dockerfile)).contains("17.0.21.1");
        assertThat(esCorregida("17.0.21.1")).as("17.0.21.1 a secas es anterior a 17.0.21.1.2").isFalse();
        assertThat(javaMinima(List.of("FROM x"))).isEmpty();
    }

    @Test
    @DisplayName("La base es la de la última etapa, con AS y --platform incluidos")
    void ultimaEtapa() {
        List<String> dockerfile = List.of(
                "FROM maven:3.9-amazoncorretto-17 AS build",
                "ENV JAVA_TOOL_OPTIONS=\"-XX:-UseBASE64Intrinsics\"",
                "FROM --platform=linux/amd64 amazoncorretto:17-alpine3.24@sha256:" + "b".repeat(64) + " AS ejecucion");
        assertThat(bases(dockerfile)).last().isEqualTo("amazoncorretto:17-alpine3.24@sha256:" + "b".repeat(64));
        assertThat(toolOptionsDeLaImagenFinal(dockerfile)).as("la de la etapa de compilación no vale").isEmpty();
    }

    @Test
    @DisplayName("JAVA_TOOL_OPTIONS: cuenta la última asignación de la etapa final")
    void ultimaAsignacion() {
        assertThat(toolOptionsDeLaImagenFinal(List.of(
                "FROM amazoncorretto:17-alpine3.24",
                "ENV JAVA_TOOL_OPTIONS=\"-XX:-UseBASE64Intrinsics\"",
                "ENV JAVA_TOOL_OPTIONS=\"\""))).contains("");
        assertThat(toolOptionsDeLaImagenFinal(List.of(
                "FROM amazoncorretto:17-alpine3.24",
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

    /** Si la referencia es Amazon Corretto 17 sobre Alpine, fijada por digest. */
    static boolean esCorrettoFijada(String base) {
        return CORRETTO.matcher(base).matches();
    }

    /** Si una versión de Corretto (17.0.21.1.2, por ejemplo) es de la línea 17 y no anterior a la corregida. */
    static boolean esCorregida(String version) {
        int[] numeros = Arrays.stream(version.split("\\.")).mapToInt(Integer::parseInt).toArray();
        return numeros[0] == CORREGIDA[0] && Arrays.compare(numeros, CORREGIDA) >= 0;
    }

    static List<String> bases(List<String> dockerfile) {
        List<String> bases = new ArrayList<>();
        for (String linea : dockerfile) {
            Matcher from = FROM.matcher(linea);
            if (from.matches()) {
                bases.add(from.group(1));
            }
        }
        return bases;
    }

    static Optional<String> javaMinima(List<String> dockerfile) {
        return dockerfile.stream().map(JAVA_MINIMA::matcher).filter(Matcher::matches).map(m -> m.group(1)).findFirst();
    }

    /** Las bases de las etapas que no comprueban la versión de Java antes de la siguiente FROM. */
    static List<String> etapasSinComprobacion(List<String> dockerfile) {
        List<String> sinComprobar = new ArrayList<>();
        String etapa = null;
        boolean comprobada = false;
        for (String linea : dockerfile) {
            Matcher from = FROM.matcher(linea);
            if (from.matches()) {
                if (etapa != null && !comprobada) {
                    sinComprobar.add(etapa);
                }
                etapa = from.group(1);
                comprobada = false;
            } else if (linea.contains(COMPROBACION)) {
                comprobada = true;
            }
        }
        if (etapa != null && !comprobada) {
            sinComprobar.add(etapa);
        }
        return sinComprobar;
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
