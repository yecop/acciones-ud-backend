package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.broker;

import co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PrecioSimulacionPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorEjecucionesSimuladasPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.EjecucionSimulada;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Enruta cada orden al broker de su lado (SCRUM-43 + SCRUM-44): NYSE/NASDAQ al broker de EE. UU.
 * (simulado o Alpaca) y LSE/TSE/ASX al simulador internacional.
 *
 * <p>Un único bean implementa los dos puertos públicos, de modo que el caso de uso internacional
 * vea el mismo objeto por {@code BrokerOrdenesPort} y por
 * {@code ProveedorEjecucionesSimuladasPort}. El mercado se resuelve desde la caché de precios,
 * nunca del ticker a ojo.</p>
 */
public class BrokerOrdenesPorMercadoAdapter implements BrokerOrdenesPort, ProveedorEjecucionesSimuladasPort {

    private final ObjectProvider<BrokerOrdenesPort> candidatos;
    private final BrokerOrdenesPort internacional;
    private final ProveedorEjecucionesSimuladasPort ejecuciones;
    private final PrecioSimulacionPort precios;
    private final Map<String, BrokerOrdenesPort> delegados = new ConcurrentHashMap<>();

    public BrokerOrdenesPorMercadoAdapter(ObjectProvider<BrokerOrdenesPort> candidatos,
                                          BrokerOrdenesPort internacional,
                                          ProveedorEjecucionesSimuladasPort ejecuciones,
                                          PrecioSimulacionPort precios) {
        this.candidatos = Objects.requireNonNull(candidatos);
        this.internacional = Objects.requireNonNull(internacional);
        this.ejecuciones = Objects.requireNonNull(ejecuciones);
        this.precios = Objects.requireNonNull(precios);
    }

    @Override
    public OrdenBroker.Respuesta enviar(OrdenBroker.Solicitud solicitud) {
        BrokerOrdenesPort delegado = delegadoPara(solicitud.ticker());
        OrdenBroker.Respuesta respuesta = delegado.enviar(solicitud);
        delegados.put(solicitud.idCliente(), delegado);
        return respuesta;
    }

    @Override
    public Optional<OrdenBroker.Respuesta> consultar(String idCliente) {
        return delegadoRegistrado(idCliente).consultar(idCliente);
    }

    @Override
    public OrdenBroker.Respuesta cancelar(String idCliente) {
        return delegadoRegistrado(idCliente).cancelar(idCliente);
    }

    @Override
    public Optional<EjecucionSimulada> obtener(String idCliente) {
        // Solo el simulador internacional entrega el identificador del fill y su hora exacta.
        return ejecuciones.obtener(idCliente);
    }

    private BrokerOrdenesPort delegadoPara(String ticker) {
        CodigoMercado mercado;
        try {
            mercado = CodigoMercado.desde(precios.obtener(ticker, false).mercadoCodigo());
        } catch (IllegalArgumentException ex) {
            throw new ValidacionException("mercado", "no es un mercado conocido");
        }
        return switch (mercado) {
            case NYSE, NASDAQ -> brokerEstadosUnidos();
            case LSE, TSE, ASX -> internacional;
        };
    }

    /** Bean del lado EE. UU.: Alpaca si está activo, si no el simulado compartido. */
    private BrokerOrdenesPort brokerEstadosUnidos() {
        return candidatos.stream()
                .filter(candidato -> candidato != this && candidato != internacional)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No hay broker configurado para NYSE/NASDAQ"));
    }

    /** Tras un reinicio no hay memoria del delegado: se prueba primero el lado EE. UU. */
    private BrokerOrdenesPort delegadoRegistrado(String idCliente) {
        BrokerOrdenesPort delegado = delegados.get(idCliente);
        return delegado == null ? brokerEstadosUnidos() : delegado;
    }
}
