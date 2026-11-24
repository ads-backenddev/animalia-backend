package com.rescateanimal.backend.controller.gestion;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Las fechas de las páginas del panel, en hora de España. Las plantillas lo
 * usan como ${@fechas.de(x)}: un Instant no tiene zona, y #temporals no sabría
 * en cuál pintarlo.
 */
@Component("fechas")
public class FechasGestion {

    private static final DateTimeFormatter FORMATO =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.of("Europe/Madrid"));

    public String de(Instant instante) {
        return instante == null ? "" : FORMATO.format(instante);
    }
}
