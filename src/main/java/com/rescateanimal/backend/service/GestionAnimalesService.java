package com.rescateanimal.backend.service;

import com.rescateanimal.backend.dto.request.ActualizarAnimalRequest;
import com.rescateanimal.backend.dto.request.CrearAnimalRequest;
import com.rescateanimal.backend.dto.response.AnimalAdopcionResponse;
import com.rescateanimal.backend.exception.AnimalNoValidoException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Alta y edición de un animal desde el panel web, donde la foto llega en el
 * mismo formulario que los datos.
 *
 * NO AÑADE NINGUNA REGLA. La app hace lo mismo en dos peticiones —POST
 * /api/fotos y luego POST /api/adopcion con la ruta—; aquí son esas dos mismas
 * llamadas, FotoService.subir (cupo diario, formato real y recodificación sin
 * EXIF) y AnimalAdopcionService.publicar o actualizar (propiedad del animal y
 * de la foto), en UNA transacción, y en este orden:
 *
 * 1. Se sube la foto, si la hay.
 * 2. Se pone su ruta real en el DTO, el mismo de la API.
 * 3. Se valida el DTO entero, con la foto ya dentro. Sin ningún valor de
 *    relleno: lo que se valida es exactamente lo que se guardaría.
 * 4. Se publica o se actualiza.
 *
 * Si algo falla después de subir la foto —la validación (AnimalNoValidoException),
 * la propiedad o la publicación—, la excepción deshace la transacción y la foto
 * se borra con ella: su fila, su archivo (FotoService.borrarSiNoSeConfirma) y
 * la subida del cupo. Ninguna foto se queda huérfana hasta la limpieza nocturna.
 */
@Service
@RequiredArgsConstructor
public class GestionAnimalesService {

    private final FotoService fotoService;
    private final AnimalAdopcionService animalAdopcionService;
    private final Validator validador;

    /**
     * @param foto el archivo del formulario; sin él, la validación responde
     *             «la foto es obligatoria»
     * @throws AnimalNoValidoException si el DTO, con la foto ya subida, no es válido
     */
    @Transactional
    public AnimalAdopcionResponse publicar(CrearAnimalRequest peticion, byte[] foto, Long usuarioId) {
        peticion.setFotoUrl(foto == null ? null : fotoService.subir(foto, usuarioId).getUrl());
        exigirValido(peticion);
        return animalAdopcionService.publicar(peticion, usuarioId);
    }

    /**
     * La propiedad del animal se comprueba ANTES de subir nada: a un animal
     * ajeno no se le sube ni la foto.
     *
     * @param foto el archivo nuevo, o null para conservar la foto que tiene
     * @throws AnimalNoValidoException si el DTO, con la foto que quedará, no es válido
     */
    @Transactional
    public AnimalAdopcionResponse actualizar(Long animalId, ActualizarAnimalRequest peticion, byte[] foto,
                                             Long usuarioId) {
        String actual = animalAdopcionService.dePropietaria(animalId, usuarioId).getFotoUrl();
        peticion.setFotoUrl(foto == null ? actual : fotoService.subir(foto, usuarioId).getUrl());
        exigirValido(peticion);
        return animalAdopcionService.actualizar(animalId, peticion, usuarioId);
    }

    /** Las validaciones del DTO, como el @Valid de la API; el primer motivo de cada campo. */
    private void exigirValido(Object peticion) {
        Map<String, String> errores = new LinkedHashMap<>();
        validador.validate(peticion).stream()
                .sorted(Comparator.comparing((ConstraintViolation<Object> v) -> v.getPropertyPath().toString())
                        .thenComparing(ConstraintViolation::getMessage))
                .forEach(v -> errores.putIfAbsent(v.getPropertyPath().toString(), v.getMessage()));
        if (!errores.isEmpty()) {
            throw new AnimalNoValidoException(errores);
        }
    }
}
