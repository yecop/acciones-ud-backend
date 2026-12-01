package co.edu.udistrital.accionesud.shared.infrastructure.adapter.out.evento;

import java.util.ArrayList;
import java.util.List;

/**
 * Entregas de eventos que esperan a que la transacción exterior libere su conexión (SCRUM-58).
 *
 * <p>En {@code afterCommit} la conexión de la transacción todavía está tomada. Si ahí un consumidor
 * abre otra transacción (las notificaciones usan {@code REQUIRES_NEW}), cada hilo retiene dos
 * conexiones; con tantas operaciones simultáneas como conexiones tiene el pool, todos quedan
 * esperando la segunda y la app se congela hasta el timeout. Por eso, mientras haya una
 * transacción exterior abierta por {@code TransaccionSpringAdapter}, las entregas se acumulan aquí
 * y se hacen al terminarla, ya sin conexión retenida.</p>
 */
public final class EntregasPendientes {

    private static final ThreadLocal<List<Runnable>> PENDIENTES = new ThreadLocal<>();

    private EntregasPendientes() {
    }

    /** Abre el registro para la transacción exterior del hilo. */
    public static void abrir() {
        PENDIENTES.set(new ArrayList<>());
    }

    /** {@code true} si hay una transacción exterior que hará las entregas al terminar. */
    public static boolean abiertas() {
        return PENDIENTES.get() != null;
    }

    public static void agregar(Runnable entrega) {
        PENDIENTES.get().add(entrega);
    }

    /** Cierra el registro y devuelve las entregas acumuladas (vacío si hubo rollback). */
    public static List<Runnable> cerrar() {
        List<Runnable> entregas = PENDIENTES.get();
        PENDIENTES.remove();
        return entregas == null ? List.of() : entregas;
    }
}
