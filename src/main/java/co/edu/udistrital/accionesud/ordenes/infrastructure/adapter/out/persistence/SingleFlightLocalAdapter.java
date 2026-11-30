package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.ordenes.application.port.out.SingleFlightPort;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/** Variante en proceso de {@link SingleFlightPort} para entornos sin PostgreSQL. */
public class SingleFlightLocalAdapter implements SingleFlightPort {

    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    @Override
    public <T> T conLock(String clientOrderId, Supplier<T> trabajo) {
        ReentrantLock lock = locks.computeIfAbsent(clientOrderId, id -> new ReentrantLock());
        lock.lock();
        try {
            return trabajo.get();
        } finally {
            lock.unlock();
        }
    }
}
