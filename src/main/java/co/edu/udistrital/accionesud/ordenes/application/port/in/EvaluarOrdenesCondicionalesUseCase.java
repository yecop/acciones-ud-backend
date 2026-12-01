package co.edu.udistrital.accionesud.ordenes.application.port.in;

/** Evalúa cotizaciones actuales y activa las órdenes cuyo precio disparador se alcanzó. */
public interface EvaluarOrdenesCondicionalesUseCase {
    int evaluar();
}
