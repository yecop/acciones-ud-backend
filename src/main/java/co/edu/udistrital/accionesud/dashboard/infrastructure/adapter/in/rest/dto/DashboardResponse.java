package co.edu.udistrital.accionesud.dashboard.infrastructure.adapter.in.rest.dto;

import co.edu.udistrital.accionesud.cuenta.application.dto.PosicionValorada;
import co.edu.udistrital.accionesud.cuenta.application.dto.ResumenPortafolio;
import co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.in.rest.util.MoneyFormatter;

import java.util.List;

/**
 * Respuesta JSON del endpoint GET /api/v1/dashboard (contrato del frontend, §4.5).
 *
 * <p>Forma exacta que consume el panel del inversionista:
 * <pre>{
 *   accionesInteres: [{ ticker, nombre, mercado, precio, variacionPorcentaje }],
 *   portafolio: { valorTotal, numeroPosiciones, gananciaPerdidaDia },
 *   alertas: []
 * }</pre>
 * Los montos van como texto con 2 decimales, igual que el resto de la API.
 *
 * <p>{@code accionesInteres} se arma a partir de las posiciones del inversionista (sus activos de
 * interés); {@code alertas} queda vacío hasta que el panel integre el módulo de alertas.</p>
 */
public class DashboardResponse {

    /** Una acción de interés del inversionista, derivada de sus posiciones. */
    public static class AccionInteres {
        private final String ticker;
        private final String nombre;
        private final String mercado;
        private final String precio;
        private final String variacionPorcentaje;

        public AccionInteres(String ticker, String nombre, String mercado, String precio,
                             String variacionPorcentaje) {
            this.ticker = ticker;
            this.nombre = nombre;
            this.mercado = mercado;
            this.precio = precio;
            this.variacionPorcentaje = variacionPorcentaje;
        }

        public String getTicker() { return ticker; }
        public String getNombre() { return nombre; }
        public String getMercado() { return mercado; }
        public String getPrecio() { return precio; }
        public String getVariacionPorcentaje() { return variacionPorcentaje; }
    }

    /** Resumen de valor del portafolio con la forma que espera el panel. */
    public static class PortafolioResumen {
        private final String valorTotal;
        private final int numeroPosiciones;
        private final String gananciaPerdidaDia;

        public PortafolioResumen(String valorTotal, int numeroPosiciones, String gananciaPerdidaDia) {
            this.valorTotal = valorTotal;
            this.numeroPosiciones = numeroPosiciones;
            this.gananciaPerdidaDia = gananciaPerdidaDia;
        }

        public String getValorTotal() { return valorTotal; }
        public int getNumeroPosiciones() { return numeroPosiciones; }
        public String getGananciaPerdidaDia() { return gananciaPerdidaDia; }
    }

    private final List<AccionInteres> accionesInteres;
    private final PortafolioResumen portafolio;
    private final List<Object> alertas;

    public DashboardResponse(List<AccionInteres> accionesInteres, PortafolioResumen portafolio,
                             List<Object> alertas) {
        this.accionesInteres = accionesInteres;
        this.portafolio = portafolio;
        this.alertas = alertas;
    }

    /**
     * Arma la respuesta con el resumen del portafolio y sus posiciones como acciones de interés.
     *
     * @param resumen    resumen del portafolio (valor total, P&amp;L, número de posiciones).
     * @param posiciones posiciones valoradas del inversionista (para las acciones de interés).
     */
    public static DashboardResponse desde(ResumenPortafolio resumen, List<PosicionValorada> posiciones) {
        List<AccionInteres> acciones = posiciones.stream()
                .map(p -> new AccionInteres(
                        p.getActivo(),
                        p.getActivo(),
                        null,
                        MoneyFormatter.format(p.getPrecioActual()),
                        MoneyFormatter.format(p.getPorcentajeGananciaPerdida())))
                .toList();
        PortafolioResumen portafolio = new PortafolioResumen(
                MoneyFormatter.format(resumen.getValorTotal()),
                resumen.getNumeroPosiciones(),
                MoneyFormatter.format(resumen.getGananciaPerdidaTotal()));
        return new DashboardResponse(acciones, portafolio, List.of());
    }

    public List<AccionInteres> getAccionesInteres() { return accionesInteres; }
    public PortafolioResumen getPortafolio() { return portafolio; }
    public List<Object> getAlertas() { return alertas; }
}
