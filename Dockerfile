# =============================================================================
# La base: Amazon Corretto 17.0.21.1.2 sobre Alpine 3.24, la misma JVM en las
# dos etapas y la misma que el JDK local de desarrollo (Java4Shell,
# CVE-2026-114938, corregida desde 17.0.21.1).
#
# FIJADA POR DIGEST, NO SOLO POR ETIQUETA. Corretto no publica una etiqueta con
# el ".1.2": reconstruye "17.0.21-alpine3.24" en el mismo sitio, asi que ese
# nombre ha sido 17.0.21 (afectada) y es hoy 17.0.21.1.2 (corregida). El
# digest sha256 no cambia nunca: es esta imagen y no otra. Dependabot
# (.github/dependabot.yml) propone cada semana el digest nuevo cuando Amazon
# reconstruye la etiqueta.
#
# Y como el digest no dice que version de Java lleva, cada etapa la comprueba al
# construir (JAVA_MINIMA): con una JVM anterior, la imagen no se construye.
# ImagenDockerTest exige las tres cosas: Corretto en Alpine, fijada por digest
# y la misma en las dos etapas, y JAVA_MINIMA de 17.0.21.1.2 o posterior.
# =============================================================================
ARG JAVA_MINIMA=17.0.21.1.2

# =============================================================================
# Etapa 1 — compilacion
# Se copian primero el wrapper y el pom para que la descarga de dependencias
# quede en una capa cacheada y no se repita en cada cambio del codigo fuente.
# Basta un JDK: mvnw descarga la version de Maven del proyecto
# (.mvn/wrapper/maven-wrapper.properties), no usa la de la imagen.
# =============================================================================
FROM amazoncorretto:17.0.21-alpine3.24@sha256:45f029c659c0205534dee537231ba394daaea0b14ecbad59b55af9135a2c5211 AS build
ARG JAVA_MINIMA
RUN v=$(java -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java\.vendor\.version = Corretto-//p') \
    && [ "$(printf '%s\n%s\n' "$JAVA_MINIMA" "$v" | sort -V | head -n1)" = "$JAVA_MINIMA" ] \
    || { echo "La base lleva Java $v, anterior a $JAVA_MINIMA (CVE-2026-114938)" >&2; exit 1; }
WORKDIR /build

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY src/ src/
RUN ./mvnw -B clean package -DskipTests

# =============================================================================
# Etapa 2 — ejecucion
# La JVM y el jar. Corretto no tiene variante JRE en Alpine, asi que la imagen
# lleva el JDK completo: unos cien megas mas, y herramientas como jcmd, que
# sirven para comprobar las banderas del proceso en el propio contenedor.
# =============================================================================
FROM amazoncorretto:17.0.21-alpine3.24@sha256:45f029c659c0205534dee537231ba394daaea0b14ecbad59b55af9135a2c5211
ARG JAVA_MINIMA
RUN v=$(java -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java\.vendor\.version = Corretto-//p') \
    && [ "$(printf '%s\n%s\n' "$JAVA_MINIMA" "$v" | sort -V | head -n1)" = "$JAVA_MINIMA" ] \
    || { echo "La base lleva Java $v, anterior a $JAVA_MINIMA (CVE-2026-114938)" >&2; exit 1; }
WORKDIR /app

# Usuario sin privilegios: la aplicacion no necesita ser root. su-exec es para
# soltar root en la entrada (docker-entrypoint.sh), no para la aplicacion.
RUN apk add --no-cache su-exec && addgroup -S spring && adduser -S spring -G spring

COPY --from=build /build/target/*.jar app.jar
RUN chown spring:spring app.jar
COPY docker-entrypoint.sh /usr/local/bin/docker-entrypoint.sh
RUN chmod 755 /usr/local/bin/docker-entrypoint.sh

# Sin "USER spring": el contenedor arranca como root SOLO para preparar la
# carpeta de fotos del volumen, que Railway monta como root, y la entrada
# ejecuta java como "spring". Ver docker-entrypoint.sh.
EXPOSE 8080

# Esta imagen es la de produccion, y arranca con el perfil prod sin depender de
# que alguien lo ponga en las variables del servicio. Sin el, la aplicacion
# arrancaria con los valores de desarrollo de application.properties: secreto
# JWT de desarrollo, correo por SMTP, sin TLS hasta PostgreSQL y con la IP del
# limite de intentos sin proxy de confianza. Con el, cada secreto que falte
# impide arrancar (application-prod.properties). PerfilProdTest lo comprueba.
ENV SPRING_PROFILES_ACTIVE=prod

# Java4Shell (CVE-2026-114938): escritura fuera de limites en el decodificador
# Base64 de HotSpot con AVX-512 VBMI (Java 17 desde 17.0.6 hasta antes de
# 17.0.21.1). La bandera apaga ese camino y deja el decodificador en Java puro.
# Va SIEMPRE, aunque la base ya sea una version corregida: es defensa en
# profundidad, y su coste es despreciable para el volumen de este backend. Va en
# dos sitios: aqui, para cualquier JVM que se lance en el contenedor, tambien con
# un comando de arranque propio que se salte docker-entrypoint.sh; y en la linea
# de java de docker-entrypoint.sh, que una JAVA_TOOL_OPTIONS o una
# JDK_JAVA_OPTIONS puestas en Railway no pueden quitar. La unica variable que
# podria, _JAVA_OPTIONS (la JVM la lee despues de la linea de comandos), la
# rechaza el propio entrypoint. ImagenDockerTest lo comprueba.
ENV JAVA_TOOL_OPTIONS="-XX:-UseBASE64Intrinsics"

ENTRYPOINT ["docker-entrypoint.sh"]
