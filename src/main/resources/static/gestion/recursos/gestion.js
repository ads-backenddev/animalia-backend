/*
 * Confirmación de las acciones del panel de gestión.
 *
 * Todo formulario con data-confirmar pide confirmación antes de enviarse, con
 * ese texto. Va en un archivo propio y no en un onsubmit porque la política de
 * seguridad del panel no admite scripts en línea.
 */
(function () {
    'use strict';

    document.addEventListener('submit', function (evento) {
        var formulario = evento.target;
        var pregunta = formulario.getAttribute('data-confirmar');
        if (pregunta && !window.confirm(pregunta)) {
            evento.preventDefault();
        }
    });
})();
