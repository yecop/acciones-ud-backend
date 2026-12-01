package co.edu.udistrital.accionesud.comisionistas.application.service;

import co.edu.udistrital.accionesud.comisionistas.application.dto.Pagina;
import co.edu.udistrital.accionesud.comisionistas.application.port.out.ComisionistasRepositoryPort;
import co.edu.udistrital.accionesud.comisionistas.domain.exception.EstrategiaDuplicadaException;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Asociacion;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Cliente;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Comisionista;
import co.edu.udistrital.accionesud.comisionistas.domain.model.EstadoEstrategia;
import co.edu.udistrital.accionesud.comisionistas.domain.model.Estrategia;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/** Repositorio en memoria para probar las reglas del servicio sin base de datos. */
class ComisionistasEnMemoria implements ComisionistasRepositoryPort {

    final Map<UUID, Comisionista> comisionistas = new LinkedHashMap<>();
    final Map<UUID, String> inversionistas = new HashMap<>();
    final List<Asociacion> asociaciones = new ArrayList<>();
    final Map<UUID, Estrategia> estrategias = new LinkedHashMap<>();

    Comisionista agregarComisionista(String nombre, boolean activo, java.time.LocalDate desde,
                                     java.time.LocalDate hasta) {
        Comisionista c = new Comisionista(UUID.randomUUID(), nombre, "LIC-" + nombre, "AMV", desde, hasta, activo);
        comisionistas.put(c.id(), c);
        return c;
    }

    UUID agregarInversionista(String nombre) {
        UUID id = UUID.randomUUID();
        inversionistas.put(id, nombre);
        return id;
    }

    @Override
    public List<Comisionista> listarComisionistas() {
        return List.copyOf(comisionistas.values());
    }

    @Override
    public Optional<Comisionista> buscarComisionista(UUID comisionistaId) {
        return Optional.ofNullable(comisionistas.get(comisionistaId));
    }

    @Override
    public boolean bloquearInversionista(UUID inversionistaId) {
        return inversionistas.containsKey(inversionistaId);
    }

    @Override
    public Optional<Asociacion> asociacionVigente(UUID inversionistaId) {
        return asociaciones.stream().filter(a -> a.inversionistaId().equals(inversionistaId) && a.vigente())
                .findFirst();
    }

    @Override
    public void guardarAsociacion(Asociacion asociacion) {
        if (asociacionVigente(asociacion.inversionistaId()).isPresent()) {
            throw new IllegalStateException("uq_asignacion_comisionista_vigente");
        }
        asociaciones.add(asociacion);
    }

    @Override
    public void finalizarAsociacion(UUID asociacionId, Instant finalizadaEn) {
        asociaciones.replaceAll(a -> a.id().equals(asociacionId) && a.vigente()
                ? new Asociacion(a.id(), a.inversionistaId(), a.comisionistaId(), a.asignadaEn(), finalizadaEn)
                : a);
    }

    private Set<UUID> asociacionesVigentesDe(UUID comisionistaId) {
        Set<UUID> ids = new java.util.HashSet<>();
        asociaciones.stream().filter(a -> a.vigente() && a.comisionistaId().equals(comisionistaId))
                .forEach(a -> ids.add(a.id()));
        return ids;
    }

    @Override
    public Pagina<Cliente> clientesDe(UUID comisionistaId, int pagina, int tamano) {
        List<Cliente> todos = asociaciones.stream()
                .filter(a -> a.vigente() && a.comisionistaId().equals(comisionistaId))
                .map(this::cliente)
                .sorted(Comparator.comparing(Cliente::nombre))
                .toList();
        return paginar(todos, pagina, tamano);
    }

    @Override
    public Optional<Cliente> clienteDe(UUID comisionistaId, UUID clienteId) {
        return asociacionVigente(clienteId).filter(a -> a.comisionistaId().equals(comisionistaId)).map(this::cliente);
    }

    private Cliente cliente(Asociacion a) {
        return new Cliente(a.inversionistaId(), inversionistas.get(a.inversionistaId()), "correo", "PRINCIPIANTE",
                "MEDIO", a.asignadaEn());
    }

    @Override
    public Pagina<Estrategia> estrategiasDe(UUID comisionistaId, UUID clienteId, EstadoEstrategia estado,
                                            int pagina, int tamano) {
        Set<UUID> vigentes = asociacionesVigentesDe(comisionistaId);
        Predicate<Estrategia> filtro = e -> vigentes.contains(e.asignacionId())
                && (clienteId == null || e.clienteId().equals(clienteId))
                && (estado == null || e.estado() == estado);
        return paginar(estrategias.values().stream().filter(filtro).toList(), pagina, tamano);
    }

    @Override
    public Optional<Estrategia> estrategiaDe(UUID comisionistaId, UUID estrategiaId) {
        return Optional.ofNullable(estrategias.get(estrategiaId))
                .filter(e -> asociacionesVigentesDe(comisionistaId).contains(e.asignacionId()));
    }

    @Override
    public void guardarEstrategia(Estrategia estrategia) {
        verificarNombre(estrategia);
        estrategias.put(estrategia.id(), estrategia);
    }

    @Override
    public void actualizarEstrategia(Estrategia estrategia) {
        verificarNombre(estrategia);
        estrategias.put(estrategia.id(), estrategia);
    }

    private void verificarNombre(Estrategia estrategia) {
        boolean repetido = estrategias.values().stream().anyMatch(e -> !e.id().equals(estrategia.id())
                && e.asignacionId().equals(estrategia.asignacionId()) && e.nombre().equals(estrategia.nombre()));
        if (repetido) {
            throw new EstrategiaDuplicadaException();
        }
    }

    private static <T> Pagina<T> paginar(List<T> todos, int pagina, int tamano) {
        int desde = Math.min(todos.size(), pagina * tamano);
        int hasta = Math.min(todos.size(), desde + tamano);
        return Pagina.de(todos.subList(desde, hasta), pagina, tamano, todos.size());
    }
}
