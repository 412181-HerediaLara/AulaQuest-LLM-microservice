package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import java.util.Map;
import java.util.OptionalInt;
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
    return published(key).orElse(((Number) parameter.defaultValue()).intValue());
  }

  /** Para quien ya tiene su propio default (p. ej. una variable de entorno).
   * @param key clave del catálogo
   * @return el valor publicado si es un entero en rango; vacío si no hay */
  public OptionalInt published(String key) {
    Cached cached = values.get(key);
    var parameter = ParameterCatalog.find(key);
    if (cached == null || parameter.isEmpty()) {
      return OptionalInt.empty();
    }
    try {
      long value = Long.parseLong(cached.value().trim());
      return parameter.get().range().contains(value)
          ? OptionalInt.of((int) value) : OptionalInt.empty();
    } catch (NumberFormatException invalid) {
      return OptionalInt.empty();
    }
  }

  /** @param value valor en texto
   * @param version versión del evento que lo trajo */
  private record Cached(String value, long version) { }
}
