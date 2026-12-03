-- Las órdenes creadas con el mercado abierto nunca se enviaban al broker: el despachador solo
-- procesaba las encoladas (creadas con el mercado cerrado). `despacho_pendiente` marca toda orden
-- que el despachador debe enviar; `encolada` queda solo para "esperando la apertura".
ALTER TABLE orden ADD COLUMN IF NOT EXISTS despacho_pendiente BOOLEAN NOT NULL DEFAULT FALSE;

-- Conserva el comportamiento previo: las encoladas MARKET/LIMIT siguen saliendo en la apertura.
-- Las órdenes antiguas que quedaron atascadas no se reenvían solas (su precio ya no es vigente).
UPDATE orden SET despacho_pendiente = TRUE
WHERE encolada = TRUE AND estado_orden_id IN (1, 2) AND tipo_orden_id IN (1, 2);

CREATE INDEX IF NOT EXISTS idx_orden_despacho_pendiente
    ON orden (programada_para NULLS FIRST, creada_en) WHERE despacho_pendiente;
