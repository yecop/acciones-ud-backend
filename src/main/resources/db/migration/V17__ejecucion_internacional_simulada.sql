-- SCRUM-44: ejecución internacional simulada.
-- No añade columnas: reutiliza orden_ejecucion (V4) y transaccion.simulada (V14).
-- Los índices facilitan las comprobaciones de idempotencia por orden y la consulta de
-- transacciones simuladas. Esta migración no depende de V16 (SCRUM-43).

CREATE INDEX IF NOT EXISTS idx_ejecucion_internacional_orden
    ON orden_ejecucion (orden_id, id_ejecucion_externa);

CREATE INDEX IF NOT EXISTS idx_transaccion_simulada_orden
    ON transaccion (simulada, orden_id);
