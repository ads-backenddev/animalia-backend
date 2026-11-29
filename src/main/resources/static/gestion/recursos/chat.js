/*
 * Chat de la protectora en el panel de gestión: consulta periódica, sin
 * WebSocket.
 *
 * Cada 5 s pide los mensajes posteriores al último que tiene en pantalla
 * (GET /gestion/api/chats/{id}/mensajes?desde=N). El envío es un POST con el
 * token CSRF en la cabecera; el servidor publica además el mensaje en el topic
 * STOMP del chat, que es por donde lo recibe la app.
 *
 * Las consultas y el marcado de leídos llevan X-Peticion-Automatica: no son
 * actividad de la persona y no alargan la sesión (VigenciaSesionGestionFilter).
 * El envío sí lo es, y no la lleva.
 *
 * Los mensajes se pintan con textContent, nunca como HTML.
 */
(function () {
    'use strict';

    var INTERVALO_MS = 5000;

    var lista = document.getElementById('mensajes');
    if (!lista) {
        return;
    }
    var chatId = lista.getAttribute('data-chat');
    var yo = lista.getAttribute('data-yo');
    var ultimo = Number(lista.getAttribute('data-ultimo')) || 0;
    var base = '/gestion/api/chats/' + encodeURIComponent(chatId);
    var formulario = document.getElementById('envio');
    var campo = document.getElementById('contenido');
    var aviso = document.getElementById('error-chat');
    var pintados = {};

    Array.prototype.forEach.call(lista.querySelectorAll('li[data-id]'), function (li) {
        pintados[li.getAttribute('data-id')] = true;
    });

    function meta(nombre) {
        var etiqueta = document.querySelector('meta[name="' + nombre + '"]');
        return etiqueta ? etiqueta.getAttribute('content') : null;
    }

    function cabeceras(automatica, conCuerpo) {
        var resultado = {'Accept': 'application/json'};
        var token = meta('csrf-token');
        var cabecera = meta('csrf-cabecera');
        if (token && cabecera) {
            resultado[cabecera] = token;
        }
        if (automatica) {
            resultado['X-Peticion-Automatica'] = '1';
        }
        if (conCuerpo) {
            resultado['Content-Type'] = 'application/json';
        }
        return resultado;
    }

    function hora(iso) {
        var fecha = new Date(iso);
        return isNaN(fecha.getTime()) ? '' : fecha.toLocaleString('es-ES', {
            day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit'
        });
    }

    /**
     * Pinta un mensaje en su sitio por id y devuelve si es del otro.
     *
     * Solo lo que llega de la consulta mueve `ultimo`, el punto desde el que se
     * pide lo siguiente. El mensaje propio recién enviado no: si el otro
     * escribió justo antes, el suyo tiene un id menor, y avanzar con el propio
     * lo saltaría para siempre. Por eso también se inserta por id y no al final.
     */
    function pintar(mensaje, desdeLaConsulta) {
        var id = String(mensaje.id);
        if (desdeLaConsulta) {
            ultimo = Math.max(ultimo, mensaje.id);
        }
        if (pintados[id]) {
            return false;
        }
        pintados[id] = true;
        var li = document.createElement('li');
        li.className = String(mensaje.emisor.id) === yo ? 'mensaje mensaje-propio' : 'mensaje';
        li.setAttribute('data-id', id);
        var texto = document.createElement('p');
        texto.className = 'mensaje-texto';
        texto.textContent = mensaje.contenido;
        var cuando = document.createElement('span');
        cuando.className = 'hora';
        cuando.textContent = hora(mensaje.createdAt);
        li.appendChild(texto);
        li.appendChild(cuando);
        var siguiente = Array.prototype.find.call(lista.children, function (otro) {
            return Number(otro.getAttribute('data-id')) > mensaje.id;
        });
        lista.insertBefore(li, siguiente || null);
        return String(mensaje.emisor.id) !== yo;
    }

    function abajo() {
        lista.scrollTop = lista.scrollHeight;
    }

    function mostrarError(texto) {
        aviso.textContent = texto;
        aviso.hidden = !texto;
    }

    /** Sin sesión, al login con el motivo que da el servidor. */
    function sesionCerrada(respuesta) {
        return respuesta.json().catch(function () {
            return {};
        }).then(function (cuerpo) {
            var motivo = cuerpo && cuerpo.motivo ? '?error=' + encodeURIComponent(cuerpo.motivo) : '';
            window.location.href = '/gestion/login' + motivo;
        });
    }

    function marcarLeidos() {
        fetch(base + '/leidos', {method: 'POST', headers: cabeceras(true, false), credentials: 'same-origin'})
            .catch(function () {
            });
    }

    function consultar() {
        fetch(base + '/mensajes?desde=' + ultimo, {headers: cabeceras(true, false), credentials: 'same-origin'})
            .then(function (respuesta) {
                if (respuesta.status === 401) {
                    return sesionCerrada(respuesta);
                }
                if (!respuesta.ok) {
                    throw new Error(String(respuesta.status));
                }
                return respuesta.json().then(function (mensajes) {
                    var hayAjenos = false;
                    mensajes.forEach(function (mensaje) {
                        hayAjenos = pintar(mensaje, true) || hayAjenos;
                    });
                    if (mensajes.length) {
                        abajo();
                    }
                    if (hayAjenos) {
                        marcarLeidos();
                    }
                    mostrarError('');
                });
            })
            .catch(function () {
                mostrarError('No se pueden cargar los mensajes nuevos. Se volverá a intentar.');
            });
    }

    formulario.addEventListener('submit', function (evento) {
        evento.preventDefault();
        var contenido = campo.value.trim();
        if (!contenido) {
            return;
        }
        fetch(base + '/mensajes', {
            method: 'POST',
            headers: cabeceras(false, true),
            credentials: 'same-origin',
            body: JSON.stringify({contenido: contenido})
        }).then(function (respuesta) {
            if (respuesta.status === 401) {
                return sesionCerrada(respuesta);
            }
            if (!respuesta.ok) {
                throw new Error(String(respuesta.status));
            }
            return respuesta.json().then(function (mensaje) {
                pintar(mensaje, false);
                abajo();
                campo.value = '';
                mostrarError('');
            });
        }).catch(function () {
            mostrarError('No se ha podido enviar el mensaje.');
        });
    });

    abajo();
    marcarLeidos();
    window.setInterval(consultar, INTERVALO_MS);
})();
