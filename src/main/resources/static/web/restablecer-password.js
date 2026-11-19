/*
 * Página del enlace de recuperación de contraseña (PaginaRestablecerController).
 *
 * Lee el token de la dirección, lo borra de la barra y, al enviar el formulario,
 * lo manda con la contraseña nueva a POST /api/auth/restablecer-password, en el
 * formato del contrato (docs/api-rest.md, §2).
 */
(function () {
    'use strict';

    // Las mismas reglas que RestablecerPasswordRequest.nuevaPassword: @NotBlank,
    // @Size(min = 8) y @MaximoBytesPassword, 72 bytes en UTF-8, el límite de BCrypt,
    // que se cuenta en bytes y no en caracteres. PaginaRestablecerTest ata los dos
    // límites al DTO; la lógica de validar() no la ejecuta ninguna prueba Java: la
    // probó la prueba de humo en Edge.
    const MINIMO = 8;
    const MAXIMO_BYTES = 72;
    const ENDPOINT = '/api/auth/restablecer-password';

    // Lo que @NotBlank considera en blanco: String.isBlank(), es decir,
    // Character.isWhitespace de Java, que deja fuera los espacios de no separación
    // (U+00A0, U+2007, U+202F). El \s de JavaScript los incluye, por eso no vale.
    const EN_BLANCO = /^[\t\n\u000B\f\r\u001C-\u0020\u1680\u2000-\u2006\u2008-\u200A\u2028\u2029\u205F\u3000]*$/;

    const MENSAJES = {
        cambiada: 'Contraseña cambiada. Ya puedes iniciar sesión en la app',
        enlaceNoValido: 'Este enlace no es válido o ha caducado. Pide uno nuevo desde la app.',
        demasiadosIntentos: 'Has hecho demasiados intentos seguidos. Espera unos minutos y vuelve a probar.',
        error: 'No se ha podido cambiar la contraseña. Inténtalo de nuevo dentro de un rato.',
        vacia: 'Escribe la contraseña nueva.',
        corta: 'La contraseña tiene que tener al menos ' + MINIMO + ' caracteres.',
        larga: 'La contraseña es demasiado larga: como máximo ' + MAXIMO_BYTES
            + ' caracteres sin tildes; las tildes, las eñes y los emojis ocupan más.',
        distintas: 'Las dos contraseñas no coinciden.'
    };

    // El token se lee una vez y se quita de la dirección en cuanto carga la
    // página: así no se queda en la barra, en la entrada del historial de la
    // pestaña ni en un marcador, y no se lo lleva quien copie la dirección o haga
    // una captura de la pantalla. Desde aquí solo vive en esta variable.
    let token = new URLSearchParams(window.location.search).get('token');
    if (window.location.search || window.location.hash) {
        window.history.replaceState(null, '', window.location.pathname);
    }

    const formulario = document.getElementById('formulario');
    const nueva = document.getElementById('nueva');
    const repetida = document.getElementById('repetida');
    const error = document.getElementById('error');
    const boton = document.getElementById('enviar');
    const resultado = document.getElementById('resultado');
    const textoBoton = boton.textContent;
    let enviando = false;

    function terminar(mensaje, clase) {
        token = null;
        formulario.reset();
        formulario.hidden = true;
        resultado.textContent = mensaje;
        resultado.className = 'aviso ' + clase;
        resultado.hidden = false;
    }

    function mostrarError(mensaje, campo) {
        error.textContent = mensaje;
        error.hidden = false;
        nueva.setAttribute('aria-invalid', String(campo === nueva));
        repetida.setAttribute('aria-invalid', String(campo === repetida));
        if (campo) {
            campo.focus();
        }
    }

    function limpiarError() {
        error.hidden = true;
        error.textContent = '';
        nueva.removeAttribute('aria-invalid');
        repetida.removeAttribute('aria-invalid');
    }

    function validar(valor, repeticion) {
        if (EN_BLANCO.test(valor)) {
            return [MENSAJES.vacia, nueva];
        }
        if (valor.length < MINIMO) {
            return [MENSAJES.corta, nueva];
        }
        if (new TextEncoder().encode(valor).length > MAXIMO_BYTES) {
            return [MENSAJES.larga, nueva];
        }
        if (valor !== repeticion) {
            return [MENSAJES.distintas, repetida];
        }
        return null;
    }

    function ocupado(si) {
        enviando = si;
        boton.disabled = si;
        boton.textContent = si ? 'Cambiando…' : textoBoton;
        formulario.setAttribute('aria-busy', String(si));
    }

    async function codigoDeError(respuesta) {
        try {
            const cuerpo = await respuesta.json();
            return cuerpo && typeof cuerpo.codigo === 'string' ? cuerpo.codigo : null;
        } catch (e) {
            return null;
        }
    }

    async function enviar(evento) {
        evento.preventDefault();
        if (enviando || !token) {
            return;
        }
        limpiarError();

        const problema = validar(nueva.value, repetida.value);
        if (problema) {
            mostrarError(problema[0], problema[1]);
            return;
        }

        ocupado(true);
        let respuesta;
        try {
            respuesta = await fetch(ENDPOINT, {
                method: 'POST',
                headers: {'Content-Type': 'application/json'},
                body: JSON.stringify({token: token, nuevaPassword: nueva.value}),
                credentials: 'omit',
                cache: 'no-store'
            });
        } catch (e) {
            ocupado(false);
            mostrarError(MENSAJES.error, null);
            return;
        }

        if (respuesta.status === 204) {
            terminar(MENSAJES.cambiada, 'aviso-ok');
            return;
        }
        const codigo = await codigoDeError(respuesta);
        if (respuesta.status === 400 && codigo === 'TOKEN_INVALIDO') {
            // Caducado, ya usado o mal copiado: el mismo mensaje para todos.
            terminar(MENSAJES.enlaceNoValido, 'aviso-error');
            return;
        }
        ocupado(false);
        mostrarError(respuesta.status === 429 ? MENSAJES.demasiadosIntentos : MENSAJES.error, null);
    }

    if (!token) {
        terminar(MENSAJES.enlaceNoValido, 'aviso-error');
        return;
    }
    formulario.addEventListener('submit', enviar);
    boton.disabled = false;
})();
