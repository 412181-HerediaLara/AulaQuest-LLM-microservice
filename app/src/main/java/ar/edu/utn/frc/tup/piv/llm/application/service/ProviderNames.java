package ar.edu.utn.frc.tup.piv.llm.application.service;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Nombres para mostrar de los proveedores, desde la configuracion.
 * Una clave sin nombre se muestra tal cual, nunca se oculta. */
@Component
public class ProviderNames {
  /** Nombre para mostrar por clave de proveedor, en minusculas. */
  private final Map<String, String> names = new HashMap<>();

  /** @param raw pares {@code clave=Nombre} separados por coma; puede ser vacio */
  public ProviderNames(@Value("${llm.consumption.provider-names:}") String raw) {
    for (String pair : raw.split(",")) {
      int separator = pair.indexOf('=');
      if (separator > 0) {
        names.put(
            pair.substring(0, separator).trim().toLowerCase(Locale.ROOT),
            pair.substring(separator + 1).trim());
      }
    }
  }

  /** @param providerKey clave del proveedor, en minusculas
   * @return el nombre configurado, o la propia clave si no hay */
  public String displayName(String providerKey) {
    String name = names.get(providerKey);
    return name == null || name.isBlank() ? providerKey : name;
  }

  /** @param query parte del nombre visible, sin distincion de mayusculas
   * @return claves cuyos nombres visibles coinciden */
  public List<String> keysMatching(String query) {
    if (query == null || query.isBlank()) {
      return List.of();
    }
    String normalized = query.trim().toLowerCase(Locale.ROOT);
    return names.entrySet().stream()
        .filter(entry -> entry.getValue().toLowerCase(Locale.ROOT).contains(normalized))
        .map(Map.Entry::getKey)
        .toList();
  }
}
