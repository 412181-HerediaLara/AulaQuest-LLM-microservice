package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Valores publicados por Backoffice, en memoria y versionados.
 * Una versión menor o igual no reemplaza a la guardada. Sin valor, o con
 * uno inválido, rige el default del catálogo; nunca hace HTTP. */
@Component
public class ParameterCache {

  /** Último valor aceptado por clave. */
  private final Map<String, Cached> values;

  /** Caché vacía: todo rige por su default de fábrica. */
  public ParameterCache() {
    values = new ConcurrentHashMap<>();
  }

  /** @param key clave recibida; una ajena al catálogo se ignora
   * @param value valor nuevo en texto
   * @param version versión del evento
   * @return si el valor quedó guardado */
  public boolean update(String key, String value, long version) {
    if (ParameterCatalog.find(key).isEmpty() || value == null) {
      return false;
    }
    var fresh = new Cached(value, version);
    var kept = values.merge(key, fresh,
        (old, next) -> next.version() > old.version() ? next : old);
    return fresh.equals(kept);
  }

  /** @param key clave del catálogo
   * @return el valor publicado si es un entero en rango; si no, el default
   * @throws IllegalArgumentException si la clave no está en el catálogo */
  public int integer(String key) {
    var parameter = ParameterCatalog.find(key).orElseThrow(
        () -> new IllegalArgumentException("Parámetro no declarado: " + key));
    int fallback = ((Number) parameter.defaultValue()).intValue();
    Cached cached = values.get(key);
    if (cached == null) {
      return fallback;
    }
    try {
      long value = Long.parseLong(cached.value().trim());
      return parameter.range().contains(value) ? (int) value : fallback;
    } catch (NumberFormatException invalid) {
      return fallback;
    }
  }

  /** @param value valor en texto
   * @param version versión del evento que lo trajo */
  private record Cached(String value, long version) { }
}
