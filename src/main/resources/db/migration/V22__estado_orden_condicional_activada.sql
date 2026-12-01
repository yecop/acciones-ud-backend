-- SCRUM-40: estado auditable para una orden cuyo precio disparador ya se alcanzó.
INSERT INTO estado_orden (id, nombre) VALUES (12, 'ACTIVADA')
ON CONFLICT (id) DO NOTHING;
