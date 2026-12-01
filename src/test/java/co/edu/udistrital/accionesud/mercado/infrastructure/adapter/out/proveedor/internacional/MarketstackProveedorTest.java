package co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.proveedor.internacional;

import co.edu.udistrital.accionesud.mercado.domain.model.Cotizacion;
import co.edu.udistrital.accionesud.mercado.infrastructure.adapter.out.proveedor.http.MercadoHttpClient;
import co.edu.udistrital.accionesud.mercado.infrastructure.config.MercadosProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.when;

/**
 * Pruebas del proveedor Marketstack: construcción del símbolo/URL, parseo de la respuesta EOD y
 * manejo de respuestas sin dato utilizable o del proveedor sin credenciales.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("MarketstackProveedor")
class MarketstackProveedorTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Mock
    private MercadoHttpClient httpClient;

    private MercadosProperties properties;

    @BeforeEach
    void setUp() {
        properties = new MercadosProperties();
    }

    private MarketstackProveedor proveedorConClave(String apiKey) {
        properties.getProveedores().getMarketstack().setApiKey(apiKey);
        return new MarketstackProveedor(properties, httpClient);
    }

    @Test
    @DisplayName("sin credenciales no está disponible y no cotiza")
    void sinCredencialesNoDisponible() {
        MarketstackProveedor proveedor = proveedorConClave(null);
        assertThat(proveedor.estaDisponible()).isFalse();
        assertThat(proveedor.cotizar("SHEL.XLON", "SHEL", Instant.now())).isEmpty();
    }

    @Test
    @DisplayName("parsea el cierre (close) de la respuesta EOD y arma la cotización")
    void parseaCierre() throws Exception {
        MarketstackProveedor proveedor = proveedorConClave("clave-test");
        var cuerpo = JSON.readTree("""
                {"data":[{"symbol":"SHEL.XLON","close":92.17,"volume":6843853,"date":"2026-03-27T00:00:00+0000"}]}
                """);
        when(httpClient.getJsonSinCache(any(), anyMap())).thenReturn(Optional.of(cuerpo));

        Optional<Cotizacion> cotizacion = proveedor.cotizar("SHEL.XLON", "SHEL",
                Instant.parse("2026-11-30T15:00:00Z"));

        assertThat(cotizacion).isPresent();
        assertThat(cotizacion.get().ticker()).isEqualTo("SHEL");
        assertThat(cotizacion.get().precio()).isEqualByComparingTo(new BigDecimal("92.17"));
        assertThat(cotizacion.get().volumen()).isEqualTo(6843853L);
        assertThat(cotizacion.get().fuente()).isEqualTo("MARKETSTACK");
    }

    @Test
    @DisplayName("REGRESIÓN: usa la fecha REAL del dato (date), no la hora de consulta")
    void usaFechaRealDelDatoNoLaDeConsulta() throws Exception {
        MarketstackProveedor proveedor = proveedorConClave("clave-test");
        var cuerpo = JSON.readTree("""
                {"data":[{"symbol":"SHEL.XLON","close":92.17,"volume":100,"date":"2026-03-27T00:00:00+0000"}]}
                """);
        when(httpClient.getJsonSinCache(any(), anyMap())).thenReturn(Optional.of(cuerpo));

        // La hora de consulta (recibidoEn) es muy posterior al cierre EOD.
        Instant recibidoEn = Instant.parse("2026-11-30T15:00:00Z");
        Optional<Cotizacion> cotizacion = proveedor.cotizar("SHEL.XLON", "SHEL", recibidoEn);

        assertThat(cotizacion).isPresent();
        // actualizadoEn debe ser la fecha del cierre, NO la de consulta: así la política de
        // antigüedad no presenta el cierre antiguo como vigente en la simulación de órdenes.
        assertThat(cotizacion.get().actualizadoEn()).isEqualTo(Instant.parse("2026-03-27T00:00:00Z"));
        assertThat(cotizacion.get().actualizadoEn()).isNotEqualTo(recibidoEn);
    }

    @Test
    @DisplayName("sin 'date' el dato se descarta (no se marca con fecha incorrecta)")
    void sinFechaSeDescarta() throws Exception {
        MarketstackProveedor proveedor = proveedorConClave("clave-test");
        var cuerpo = JSON.readTree("{\"data\":[{\"close\":92.17,\"volume\":100}]}");
        when(httpClient.getJsonSinCache(any(), anyMap())).thenReturn(Optional.of(cuerpo));

        assertThat(proveedor.cotizar("SHEL.XLON", "SHEL", Instant.now())).isEmpty();
    }

    @Test
    @DisplayName("solo soporta LSE; no cubre TSE ni ASX en el plan gratuito")
    void soportaSoloLse() {
        MarketstackProveedor proveedor = proveedorConClave("clave-test");
        assertThat(proveedor.soporta(co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado.LSE)).isTrue();
        assertThat(proveedor.soporta(co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado.TSE)).isFalse();
        assertThat(proveedor.soporta(co.edu.udistrital.accionesud.mercado.domain.model.CodigoMercado.ASX)).isFalse();
    }

    @Test
    @DisplayName("al ser un dato EOD, no se reconsulta el mismo ticker antes de 24 h (por defecto)")
    void intervaloDeReconsultaPorDefectoEsUnDia() {
        assertThat(proveedorConClave("clave-test").intervaloMinimoReconsulta())
                .isEqualTo(java.time.Duration.ofHours(24));
    }

    @Test
    @DisplayName("la URL lleva el símbolo y el access_key del proveedor")
    void construyeUrlConSimboloYClave() throws Exception {
        MarketstackProveedor proveedor = proveedorConClave("clave-test");
        var cuerpo = JSON.readTree("{\"data\":[{\"close\":1.0,\"date\":\"2026-03-27T00:00:00+0000\"}]}");
        when(httpClient.getJsonSinCache(any(), anyMap())).thenReturn(Optional.of(cuerpo));

        proveedor.cotizar("SHEL.XLON", "SHEL", Instant.now());

        ArgumentCaptor<String> url = ArgumentCaptor.forClass(String.class);
        org.mockito.Mockito.verify(httpClient).getJsonSinCache(url.capture(), anyMap());
        assertThat(url.getValue()).contains("/eod/latest");
        assertThat(url.getValue()).contains("symbols=SHEL.XLON");
        assertThat(url.getValue()).contains("access_key=clave-test");
    }

    @Test
    @DisplayName("respuesta sin 'close' o con data vacía no produce cotización")
    void respuestaSinCierre() throws Exception {
        MarketstackProveedor proveedor = proveedorConClave("clave-test");
        when(httpClient.getJsonSinCache(any(), anyMap()))
                .thenReturn(Optional.of(JSON.readTree("{\"data\":[]}")));

        assertThat(proveedor.cotizar("SHEL.XLON", "SHEL", Instant.now())).isEmpty();
    }

    @Test
    @DisplayName("si el cliente HTTP devuelve vacío (error del proveedor) no hay cotización")
    void errorDelProveedor() {
        MarketstackProveedor proveedor = proveedorConClave("clave-test");
        when(httpClient.getJsonSinCache(any(), anyMap())).thenReturn(Optional.empty());

        assertThat(proveedor.cotizar("SHEL.XLON", "SHEL", Instant.now())).isEmpty();
    }
}
