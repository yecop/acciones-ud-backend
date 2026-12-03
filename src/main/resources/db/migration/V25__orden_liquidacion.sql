-- Liquidación de órdenes: lo ejecutado actualiza la posición y el saldo, y lo que no se ejecuta
-- devuelve la reserva. Estos campos hacen la liquidación incremental e idempotente.
--   cantidad_liquidada: acciones ya aplicadas a la posición.
--   monto_liquidado:    dinero ya cobrado (compra, total + comisión) o abonado (venta, total - comisión).
--   liquidacion_cerrada: la orden terminó y ya se liberó lo que sobró de la reserva.
ALTER TABLE orden ADD COLUMN IF NOT EXISTS cantidad_liquidada INTEGER NOT NULL DEFAULT 0
    CHECK (cantidad_liquidada >= 0);
ALTER TABLE orden ADD COLUMN IF NOT EXISTS monto_liquidado NUMERIC(18,2) NOT NULL DEFAULT 0
    CHECK (monto_liquidado >= 0);
ALTER TABLE orden ADD COLUMN IF NOT EXISTS liquidacion_cerrada BOOLEAN NOT NULL DEFAULT FALSE;
