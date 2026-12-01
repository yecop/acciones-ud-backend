-- SCRUM-53: propuestas de órdenes del comisionista a su cliente.
-- V14 dejó propuesta_orden atada a una estrategia y con otros estados. La propuesta pertenece a la
-- relación vigente (asignacion_comisionista), la estrategia es opcional y el ciclo de vida es:
-- PENDIENTE_APROBACION -> APROBADA -> FIRMADA, o RECHAZADA / VENCIDA.

ALTER TABLE propuesta_orden DROP CONSTRAINT IF EXISTS propuesta_orden_estado_check;

ALTER TABLE propuesta_orden
    ADD COLUMN asignacion_id UUID REFERENCES asignacion_comisionista(id),
    ADD COLUMN titulo VARCHAR(80),
    ADD COLUMN nota VARCHAR(500),
    ADD COLUMN motivo_rechazo VARCHAR(300),
    ADD COLUMN actualizada_en TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN firmada_en TIMESTAMPTZ,
    ALTER COLUMN estrategia_id DROP NOT NULL;

-- Filas previas (si las hubiera): se llevan al modelo nuevo antes de exigir las columnas.
UPDATE propuesta_orden p
SET asignacion_id = e.asignacion_id
FROM estrategia_cliente e
WHERE e.id = p.estrategia_id AND p.asignacion_id IS NULL;

UPDATE propuesta_orden
SET titulo = coalesce(titulo, 'Propuesta'),
    vence_en = coalesce(vence_en, creada_en),
    estado = CASE estado
                 WHEN 'BORRADOR' THEN 'PENDIENTE_APROBACION'
                 WHEN 'PENDIENTE' THEN 'PENDIENTE_APROBACION'
                 WHEN 'ACEPTADA' THEN 'APROBADA'
                 WHEN 'EXPIRADA' THEN 'VENCIDA'
                 ELSE estado
             END;

UPDATE propuesta_orden SET motivo_rechazo = 'Sin motivo registrado'
WHERE estado = 'RECHAZADA' AND motivo_rechazo IS NULL;

ALTER TABLE propuesta_orden
    ALTER COLUMN asignacion_id SET NOT NULL,
    ALTER COLUMN titulo SET NOT NULL,
    ALTER COLUMN vence_en SET NOT NULL,
    ADD CONSTRAINT propuesta_orden_estado_check
        CHECK (estado IN ('PENDIENTE_APROBACION', 'APROBADA', 'FIRMADA', 'RECHAZADA', 'VENCIDA')),
    ADD CONSTRAINT ck_propuesta_orden_rechazo
        CHECK (estado <> 'RECHAZADA' OR motivo_rechazo IS NOT NULL),
    ADD CONSTRAINT ck_propuesta_orden_firma
        CHECK ((estado = 'FIRMADA') = (firmada_en IS NOT NULL));

CREATE INDEX idx_propuesta_orden_asignacion ON propuesta_orden(asignacion_id, creada_en DESC);
-- El job de vencimiento solo recorre las que siguen vigentes.
CREATE INDEX idx_propuesta_orden_vigente_vence ON propuesta_orden(vence_en)
    WHERE estado IN ('PENDIENTE_APROBACION', 'APROBADA');

-- Orden de las órdenes dentro de la propuesta.
ALTER TABLE propuesta_orden_item ADD COLUMN posicion SMALLINT NOT NULL DEFAULT 0;

-- Historial visible para el cliente y el comisionista (la auditoría queda en auditoria_evento).
CREATE TABLE propuesta_orden_historial (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    propuesta_id UUID NOT NULL REFERENCES propuesta_orden(id) ON DELETE CASCADE,
    estado VARCHAR(20) NOT NULL,
    actor_tipo VARCHAR(15) NOT NULL CHECK (actor_tipo IN ('COMISIONISTA', 'INVERSIONISTA', 'SISTEMA')),
    actor_id UUID REFERENCES usuario(id),
    motivo VARCHAR(300),
    registrado_en TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_propuesta_orden_historial ON propuesta_orden_historial(propuesta_id, id);
