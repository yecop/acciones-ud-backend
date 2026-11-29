-- SCRUM-55: watchlist y alertas de precio.
-- Un elemento de la watchlist se elimina sin borrarlo para poder reactivarlo.
ALTER TABLE lista_observacion_item ADD COLUMN activa BOOLEAN NOT NULL DEFAULT TRUE;
-- La misma regla no se repite: si ya existe (activa o no) se reactiva en vez de crear otra.
CREATE UNIQUE INDEX uq_alerta_precio_regla ON alerta_precio(inversionista_id, accion_id, condicion, umbral);
