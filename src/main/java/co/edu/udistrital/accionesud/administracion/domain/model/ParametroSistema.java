package co.edu.udistrital.accionesud.administracion.domain.model;

import java.util.Objects;

/** Parámetro de negocio editable de {@code parametro_sistema}. */
public record ParametroSistema(String clave, String valor, String descripcion) {

    public ParametroSistema {
        Objects.requireNonNull(clave, "La clave del parámetro es obligatoria");
        Objects.requireNonNull(valor, "El valor del parámetro es obligatorio");
        clave = clave.strip();
        if (clave.isEmpty()) {
            throw new IllegalArgumentException("La clave del parámetro es obligatoria");
        }
        valor = valor.strip();
    }

    public boolean mismoValor(String otroValor, String otraDescripcion) {
        return valor.equals(otroValor == null ? null : otroValor.strip())
                && java.util.Objects.equals(descripcion, otraDescripcion);
    }
}
