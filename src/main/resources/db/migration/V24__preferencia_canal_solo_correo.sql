-- No hay proveedor de SMS ni de WhatsApp: el único canal externo es el correo (EMAIL = 2).
-- Quien tenía SMS (1) o WhatsApp (3) pasa a recibir por correo, para no quedarse sin avisos.
INSERT INTO preferencia_canal (inversionista_id, canal_id)
SELECT DISTINCT inversionista_id, 2 FROM preferencia_canal WHERE canal_id IN (1, 3)
ON CONFLICT (inversionista_id, canal_id) DO NOTHING;

DELETE FROM preferencia_canal WHERE canal_id IN (1, 3);
