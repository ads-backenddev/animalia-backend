-- ---------------------------------------------------------------------------
-- V20 - Las URLs de las fotos pasan a ser la ruta relativa /fotos/<nombre>
--
-- Hasta ahora cada foto_url guardaba la URL absoluta, la base configurada en
-- app.fotos.url-publica mas el nombre. Esa base no valia para todos los
-- clientes a la vez: localhost no existe dentro del emulador de Android,
-- 10.0.2.2 no existe en el PC del panel, y un cambio de dominio dejaria rotas
-- todas las filas. Desde aqui se guarda y se devuelve /fotos/<nombre>, y cada
-- cliente la completa con su propia base (AlmacenFotosService).
--
-- QUE FILAS SE CONVIERTEN: solo las que son una foto de este almacen, una URL
-- absoluta http(s) que acaba en /fotos/ y un nombre valido (un UUID en
-- minusculas y .jpg o .png, el patron de AlmacenFotosService). Se queda solo
-- desde /fotos/: la base desaparece sea cual sea, la de desarrollo o la de
-- produccion.
--
-- QUE FILAS NO SE TOCAN: las URLs externas, anteriores a POST /api/fotos, que
-- el backend no aloja ni puede borrar (docs/api-rest.md, §20). Siguen como
-- estaban y la API las devuelve tal cual; exigirPropia ya no las acepta en una
-- escritura nueva. Las que ya son relativas tampoco cambian, asi que repetir
-- la migracion a mano no estropea nada.
--
-- Las cuatro tablas con foto_url son las de FotoRepository.sinUsoAnterioresA.
-- Ningun indice ni restriccion depende de la columna, y la tabla FOTO guarda el
-- nombre, no la URL: no cambia.
-- ---------------------------------------------------------------------------

UPDATE usuario
SET foto_url = '/fotos/' || substring(foto_url FROM '[^/]*$')
WHERE foto_url ~ '^https?://.+/fotos/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\.(jpg|png)$';

UPDATE alerta
SET foto_url = '/fotos/' || substring(foto_url FROM '[^/]*$')
WHERE foto_url ~ '^https?://.+/fotos/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\.(jpg|png)$';

UPDATE avistamiento
SET foto_url = '/fotos/' || substring(foto_url FROM '[^/]*$')
WHERE foto_url ~ '^https?://.+/fotos/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\.(jpg|png)$';

UPDATE animal_adopcion
SET foto_url = '/fotos/' || substring(foto_url FROM '[^/]*$')
WHERE foto_url ~ '^https?://.+/fotos/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\.(jpg|png)$';
