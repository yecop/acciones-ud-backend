package co.edu.udistrital.accionesud.cuenta.infrastructure.adapter.out.persistence;

import co.edu.udistrital.accionesud.cuenta.application.port.out.PortafolioRepositoryPort;
import co.edu.udistrital.accionesud.cuenta.domain.model.Portafolio;
import co.edu.udistrital.accionesud.cuenta.domain.model.Posicion;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Adaptador de salida JDBC del portafolio: lee las posiciones reales del inversionista desde la
 * tabla {@code posicion}, uniendo {@code cuenta_corretaje} por {@code inversionista_id} y
 * {@code accion} para obtener el ticker.
 *
 * <p>El {@code usuarioId} que recibe es el UUID del inversionista (subject del token). Si no es un
 * UUID válido o no tiene cuenta, devuelve vacío para que el servicio entregue un portafolio vacío
 * (mismo comportamiento que para un usuario nuevo). El precio promedio de compra cumple el rol de
 * «precio de compra» de la posición; su valoración de mercado la aporta la caché de precios.</p>
 */
public class PortafolioJdbcRepository implements PortafolioRepositoryPort {

    private final JdbcTemplate jdbc;

    public PortafolioJdbcRepository(JdbcTemplate jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }

    @Override
    public Optional<Portafolio> buscarPorUsuario(String usuarioId) {
        UUID inversionistaId;
        try {
            inversionistaId = UUID.fromString(usuarioId);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }

        Optional<UUID> cuentaId = jdbc.query("SELECT id FROM cuenta_corretaje WHERE inversionista_id=?",
                (rs, i) -> rs.getObject(1, UUID.class), inversionistaId).stream().findFirst();
        if (cuentaId.isEmpty()) {
            return Optional.empty();
        }

        List<Posicion> posiciones = jdbc.query("""
                SELECT a.ticker, p.cantidad, p.precio_promedio_compra
                FROM posicion p
                JOIN accion a ON a.id=p.accion_id
                WHERE p.cuenta_id=? AND p.cantidad > 0
                ORDER BY a.ticker ASC
                """, (rs, i) -> new Posicion(
                        rs.getString("ticker"),
                        BigDecimal.valueOf(rs.getInt("cantidad")),
                        rs.getBigDecimal("precio_promedio_compra")),
                cuentaId.get());

        return Optional.of(new Portafolio(usuarioId, posiciones));
    }
}
