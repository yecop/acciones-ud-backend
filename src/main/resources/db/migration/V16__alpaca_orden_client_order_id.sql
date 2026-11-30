-- SCRUM-43: idempotencia ante Alpaca y control de reintentos por orden.
-- client_order_id = UUID de la orden; nunca se regenera (ni en reintentos ni tras reinicio).
-- Se deja NULLABLE (con UNIQUE): Postgres permite varios NULL y así las órdenes creadas por otros
-- flujos (#20, #25, #26) no se rompen; el adaptador Alpaca lo llena al enviar cada orden.
ALTER TABLE orden
    ADD COLUMN client_order_id VARCHAR(64),
    ADD COLUMN estado_externo VARCHAR(32),
    ADD COLUMN sincronizado_externo_en TIMESTAMPTZ,
    ADD COLUMN intentos_envio SMALLINT NOT NULL DEFAULT 0,
    ADD COLUMN primer_intento_en TIMESTAMPTZ,
    ADD COLUMN ultimo_intento_en TIMESTAMPTZ;

-- El backfill se hace desde id, nunca desde clave_idempotencia (esa clave es por cuenta).
UPDATE orden SET client_order_id = id::text WHERE client_order_id IS NULL;

-- Sin SET NOT NULL: UNIQUE admite varias filas con NULL.
ALTER TABLE orden ADD CONSTRAINT uq_orden_client_order_id UNIQUE (client_order_id);
CREATE INDEX idx_orden_estado_externo ON orden(estado_externo);

-- [C13-MAYOR] Solo la lista blanca del adaptador; cualquier otro valor se graba 'unknown'.
ALTER TABLE orden ADD CONSTRAINT ck_orden_estado_externo
    CHECK (estado_externo IS NULL OR estado_externo IN
    ('new','accepted','partially_filled','filled','canceled','rejected','expired',
     'pending_cancel','stopped','unknown'));
-- El límite superior lo fija la aplicación (accionesud.integraciones.alpaca-ordenes.maximo-intentos),
-- configurable; la BD solo garantiza que el contador no sea negativo.
ALTER TABLE orden ADD CONSTRAINT ck_orden_intentos_envio
    CHECK (intentos_envio >= 0);
