-- SCRUM-45: conservar el detalle de la liquidación junto a la comisión.
-- Columnas nullable para no romper INSERT existentes (p. ej. el de SCRUM-43).
-- No depende del contenido de V16 ni de V17.
ALTER TABLE comision ADD COLUMN IF NOT EXISTS trace_id VARCHAR(64);
ALTER TABLE comision ADD COLUMN IF NOT EXISTS orden_id UUID;
UPDATE comision c
   SET orden_id = t.orden_id
  FROM transaccion t
 WHERE c.transaccion_id = t.id
   AND c.orden_id IS NULL;
CREATE INDEX IF NOT EXISTS idx_comision_orden ON comision(orden_id);
