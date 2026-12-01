-- SCRUM-54: sesión de Stripe Checkout que originó la suscripción. Permite retomar una sesión
-- abierta en vez de crear otra y reconocer el aviso de una sesión vencida.
ALTER TABLE suscripcion ADD COLUMN sesion_pago_id VARCHAR(120) UNIQUE;
