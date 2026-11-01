package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Versioned Backoffice parameter values keyed by {@code (organization, key)}.
 * Organization events update one slot; platform events update the shared
 * default. Topic replay rebuilds this in-memory cache after a restart. */
@Component
public class ParameterCache {

  /** Último valor aceptado por {@code (organización, clave)}; la organización
   * nula es el default de plataforma. */
  private final Map<Slot, Cached> values;
  /** Organización del request o evento en curso, o nulo fuera de uno. */
  private final OrganizationScopeContext scope;

  /** Caché vacía y sin contexto: todo rige por el default de plataforma. */
  public ParameterCache() {
    this(null);
  }

  /** @param scopeParam organización del request o evento en curso, o nulo */
  @Autowired
  public ParameterCache(@Autowired(required = false) OrganizationScopeContext scopeParam) {
    values = new ConcurrentHashMap<>();
    scope = scopeParam;
  }

  /** @param organizationId organización del evento, o nulo para plataforma
   * @param key clave recibida; una ajena al catálogo se ignora
   * @param value valor nuevo en texto
   * @param version versión del evento
   * @return si el valor quedó guardado */
  public boolean update(UUID organizationId, String key, String value, long version) {
    if (ParameterCatalog.find(key).isEmpty() || value == null) {
      return false;
    }
    var fresh = new Cached(value, version);
    var kept = values.merge(new Slot(organizationId, key), fresh,
        (old, next) -> next.version() > old.version() ? next : old);
    return fresh.equals(kept);
  }

  /** @param key clave del catálogo
   * @return el valor vigente de la organización en curso, si es un entero en
   *     rango; si no, el default del catálogo
   * @throws IllegalArgumentException si la clave no está en el catálogo */
  public int integer(String key) {
    var parameter = ParameterCatalog.find(key).orElseThrow(
        () -> new IllegalArgumentException("Parámetro no declarado: " + key));
    return published(key).orElse(((Number) parameter.defaultValue()).intValue());
  }

  /** Para quien ya tiene su propio default (p. ej. una variable de entorno).
   * @param key clave del catálogo
   * @return el valor publicado para la organización en curso si es un entero
   *     en rango; vacío si no hay */
  public OptionalInt published(String key) {
    return published(currentOrganization().orElse(null), key);
  }

  /** @param organizationId organización consultada, o nulo para plataforma
   * @param key clave del catálogo
   * @return su valor propio y, si no tiene, el default de plataforma, si es un
   *     entero en rango; vacío si no hay */
  public OptionalInt published(UUID organizationId, String key) {
    var parameter = ParameterCatalog.find(key);
    if (parameter.isEmpty()) {
      return OptionalInt.empty();
    }
    Cached cached = organizationId == null ? null : values.get(new Slot(organizationId, key));
    if (cached == null) {
      cached = values.get(new Slot(null, key));
    }
    if (cached == null) {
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

  private Optional<UUID> currentOrganization() {
    return scope == null ? Optional.empty() : scope.organizationId();
  }

  /** @param organizationId organización dueña del valor, nula para plataforma
   * @param key clave del catálogo */
  private record Slot(UUID organizationId, String key) { }

  /** @param value valor en texto
   * @param version versión del evento que lo trajo */
  private record Cached(String value, long version) { }
}
