package co.edu.udistrital.accionesud.ordenes.infrastructure.adapter.out.broker;

import co.edu.udistrital.accionesud.ordenes.application.dto.PrecioSimulacion;
import co.edu.udistrital.accionesud.ordenes.application.port.out.PrecioSimulacionPort;
import co.edu.udistrital.accionesud.ordenes.application.port.out.ProveedorEjecucionesSimuladasPort;
import co.edu.udistrital.accionesud.ordenes.domain.model.EjecucionSimulada;
import co.edu.udistrital.accionesud.shared.application.port.out.BrokerOrdenesPort;
import co.edu.udistrital.accionesud.shared.domain.broker.OrdenBroker;
import co.edu.udistrital.accionesud.shared.domain.exception.ValidacionException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** SCRUM-44 + SCRUM-43: el router elige el broker por mercado y conserva el delegado por orden. */
class BrokerOrdenesPorMercadoAdapterTest {

    private static final Instant AHORA = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void nyseYNasdaqVanAlBrokerDeEstadosUnidos() {
        BrokerFalso estadosUnidos = new BrokerFalso("us");
        BrokerInternacionalFalso internacional = new BrokerInternacionalFalso();
        BrokerOrdenesPorMercadoAdapter router = router(estadosUnidos, internacional,
                Map.of("AAPL", "NASDAQ", "IBM", "NYSE"));

        OrdenBroker.Solicitud apple = solicitud("AAPL");
        OrdenBroker.Respuesta respuesta = router.enviar(apple);
        router.enviar(solicitud("IBM"));

        assertThat(estadosUnidos.enviadas).extracting(OrdenBroker.Solicitud::ticker)
                .containsExactly("AAPL", "IBM");
        assertThat(internacional.enviadas).isEmpty();
        assertThat(respuesta.idExterno()).isEqualTo("us-" + apple.idCliente());
        assertThat(router.consultar(apple.idCliente())).contains(respuesta);
    }

    @Test
    void lseTseYAsxVanAlSimuladorInternacional() {
        BrokerFalso estadosUnidos = new BrokerFalso("us");
        BrokerInternacionalFalso internacional = new BrokerInternacionalFalso();
        BrokerOrdenesPorMercadoAdapter router = router(estadosUnidos, internacional,
                Map.of("HSBA.L", "LSE", "7203.T", "TSE", "BHP.AX", "ASX"));

        for (String ticker : List.of("HSBA.L", "7203.T", "BHP.AX")) {
            router.enviar(solicitud(ticker));
        }

        assertThat(internacional.enviadas).extracting(OrdenBroker.Solicitud::ticker)
                .containsExactly("HSBA.L", "7203.T", "BHP.AX");
        assertThat(estadosUnidos.enviadas).isEmpty();
    }

    @Test
    void mercadoDesconocidoSeRechazaSinEnviarNada() {
        BrokerFalso estadosUnidos = new BrokerFalso("us");
        BrokerInternacionalFalso internacional = new BrokerInternacionalFalso();
        BrokerOrdenesPorMercadoAdapter router = router(estadosUnidos, internacional, Map.of("XYZ", "OTC"));

        assertThatThrownBy(() -> router.enviar(solicitud("XYZ"))).isInstanceOf(ValidacionException.class);
        assertThat(estadosUnidos.enviadas).isEmpty();
        assertThat(internacional.enviadas).isEmpty();
    }

    @Test
    void consultarCancelarYObtenerRespetaElDelegadoElegido() {
        BrokerFalso estadosUnidos = new BrokerFalso("us");
        BrokerInternacionalFalso internacional = new BrokerInternacionalFalso();
        BrokerOrdenesPorMercadoAdapter router = router(estadosUnidos, internacional, Map.of("HSBA.L", "LSE"));

        OrdenBroker.Solicitud solicitud = solicitud("HSBA.L");
        OrdenBroker.Respuesta respuesta = router.enviar(solicitud);
        assertThat(router.cancelar(solicitud.idCliente()).estado()).isEqualTo(OrdenBroker.Estado.CANCELADA);
        assertThat(internacional.cancelados).containsExactly(solicitud.idCliente());
        assertThat(estadosUnidos.cancelados).isEmpty();
        assertThat(router.obtener(solicitud.idCliente()))
                .contains(internacional.ejecuciones.get(solicitud.idCliente()));
    }

    @Test
    void trasReinicioConsultaAlBrokerDeEstadosUnidosSiNoHayDelegadoRegistrado() {
        BrokerFalso estadosUnidos = new BrokerFalso("us");
        BrokerInternacionalFalso internacional = new BrokerInternacionalFalso();
        OrdenBroker.Respuesta respuesta = estadosUnidos.enviar(solicitud("AAPL"));

        BrokerOrdenesPorMercadoAdapter reiniciado = router(estadosUnidos, internacional,
                Map.of("AAPL", "NASDAQ"));

        assertThat(reiniciado.consultar(respuesta.idCliente())).contains(respuesta);
    }

    private static BrokerOrdenesPorMercadoAdapter router(BrokerFalso estadosUnidos,
                                                         BrokerInternacionalFalso internacional,
                                                         Map<String, String> mercados) {
        PrecioSimulacionPort precios = (ticker, obligatoria) -> new PrecioSimulacion(
                ticker, mercados.getOrDefault(ticker, "DESCONOCIDO"), BigDecimal.TEN, AHORA,
                false, null, null, true, null);
        @SuppressWarnings("unchecked")
        ObjectProvider<BrokerOrdenesPort> proveedor = mock(ObjectProvider.class);
        when(proveedor.stream()).thenAnswer(inv -> Stream.of(estadosUnidos, internacional));
        return new BrokerOrdenesPorMercadoAdapter(proveedor, internacional, internacional, precios);
    }

    private static OrdenBroker.Solicitud solicitud(String ticker) {
        return new OrdenBroker.Solicitud(UUID.randomUUID().toString(), ticker, OrdenBroker.Lado.COMPRA,
                2, OrdenBroker.Tipo.MARKET, null, null);
    }

    private static class BrokerFalso implements BrokerOrdenesPort {

        private final String prefijo;
        final List<OrdenBroker.Solicitud> enviadas = new ArrayList<>();
        final List<String> cancelados = new ArrayList<>();
        final Map<String, OrdenBroker.Respuesta> ordenes = new HashMap<>();

        BrokerFalso(String prefijo) {
            this.prefijo = prefijo;
        }

        @Override
        public OrdenBroker.Respuesta enviar(OrdenBroker.Solicitud solicitud) {
            enviadas.add(solicitud);
            OrdenBroker.Respuesta respuesta = new OrdenBroker.Respuesta(prefijo + "-" + solicitud.idCliente(),
                    solicitud.idCliente(), OrdenBroker.Estado.ACEPTADA, solicitud.cantidad(),
                    BigDecimal.TEN, null);
            ordenes.put(solicitud.idCliente(), respuesta);
            return respuesta;
        }

        @Override
        public Optional<OrdenBroker.Respuesta> consultar(String idCliente) {
            return Optional.ofNullable(ordenes.get(idCliente));
        }

        @Override
        public OrdenBroker.Respuesta cancelar(String idCliente) {
            cancelados.add(idCliente);
            OrdenBroker.Respuesta actual = ordenes.get(idCliente);
            OrdenBroker.Respuesta cancelada = new OrdenBroker.Respuesta(actual.idExterno(), idCliente,
                    OrdenBroker.Estado.CANCELADA, actual.cantidadEjecutada(), actual.precioPromedio(), null);
            ordenes.put(idCliente, cancelada);
            return cancelada;
        }
    }

    private static final class BrokerInternacionalFalso extends BrokerFalso
            implements ProveedorEjecucionesSimuladasPort {

        final Map<String, EjecucionSimulada> ejecuciones = new HashMap<>();

        BrokerInternacionalFalso() {
            super("int");
        }

        @Override
        public OrdenBroker.Respuesta enviar(OrdenBroker.Solicitud solicitud) {
            OrdenBroker.Respuesta respuesta = super.enviar(solicitud);
            ejecuciones.put(solicitud.idCliente(), ejecucion(respuesta));
            return respuesta;
        }

        @Override
        public Optional<EjecucionSimulada> obtener(String idCliente) {
            return Optional.ofNullable(ejecuciones.get(idCliente));
        }

        EjecucionSimulada ejecucion(OrdenBroker.Respuesta respuesta) {
            return new EjecucionSimulada(UUID.randomUUID(), "fill-" + respuesta.idExterno(), "LSE",
                    respuesta.cantidadEjecutada(), respuesta.precioPromedio(), AHORA, "trace", true);
        }
    }
}
