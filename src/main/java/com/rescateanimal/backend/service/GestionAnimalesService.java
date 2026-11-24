package com.rescateanimal.backend.service;

import com.rescateanimal.backend.dto.request.ActualizarAnimalRequest;
import com.rescateanimal.backend.dto.request.CrearAnimalRequest;
import com.rescateanimal.backend.dto.response.AnimalAdopcionResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Alta y edición de un animal desde el panel web, donde la foto llega en el
 * mismo formulario que los datos.
 *
 * NO AÑADE NINGUNA REGLA. La app hace lo mismo en dos peticiones —POST
 * /api/fotos y luego POST /api/adopcion con la ruta—; aquí son las mismas dos
 * llamadas, FotoService.subir (cupo diario, formato real y recodificación sin
 * EXIF) y AnimalAdopcionService.publicar o actualizar (propiedad del animal y
 * de la foto), en UNA transacción. Es lo único que aporta: si la publicación
 * falla, la foto recién subida se deshace con ella —su fila, su archivo y la
 * subida del cupo— en vez de quedarse huérfana hasta la limpieza nocturna.
 */
@Service
@RequiredArgsConstructor
public class GestionAnimalesService {

    private final FotoService fotoService;
    private final AnimalAdopcionService animalAdopcionService;

    /**
     * @param foto el archivo del formulario, obligatorio al publicar
     */
    @Transactional
    public AnimalAdopcionResponse publicar(CrearAnimalRequest peticion, byte[] foto, Long usuarioId) {
        peticion.setFotoUrl(fotoService.subir(foto, usuarioId).getUrl());
        return animalAdopcionService.publicar(peticion, usuarioId);
    }

    /**
     * @param foto el archivo nuevo, o null para conservar la foto que tiene
     */
    @Transactional
    public AnimalAdopcionResponse actualizar(Long animalId, ActualizarAnimalRequest peticion, byte[] foto,
                                             Long usuarioId) {
        peticion.setFotoUrl(foto == null
                ? animalAdopcionService.dePropietaria(animalId, usuarioId).getFotoUrl()
                : fotoService.subir(foto, usuarioId).getUrl());
        return animalAdopcionService.actualizar(animalId, peticion, usuarioId);
    }
}
