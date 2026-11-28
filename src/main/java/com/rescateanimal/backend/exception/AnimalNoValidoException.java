package com.rescateanimal.backend.exception;

import lombok.Getter;

import java.util.Map;

/**
 * Los datos de un animal del panel web no pasan las validaciones de su DTO
 * (CrearAnimalRequest o ActualizarAnimalRequest), comprobadas después de subir
 * la foto, con su ruta real ya puesta.
 *
 * Es una RuntimeException a propósito: al salir de GestionAnimalesService
 * deshace la transacción, y con ella la foto recién subida (su fila, su
 * archivo y la subida del cupo). El panel la recoge para volver a pintar el
 * formulario con los errores; GlobalExceptionHandler la convierte en un 400
 * VALIDACION si llegara a salir por otro camino.
 */
@Getter
public class AnimalNoValidoException extends RuntimeException {

    /** Campo rechazado -> motivo, el primero de cada campo. */
    private final Map<String, String> errores;

    public AnimalNoValidoException(Map<String, String> errores) {
        super("Los datos del animal no son válidos");
        this.errores = Map.copyOf(errores);
    }
}
