package ar.edu.utn.frc.tup.piv.llm.application.service;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

// Una entrada sin ":free" habilita el modelo y su variante gratuita; una con
// ":free" habilita solo la gratuita, así listar la variante sin costo no abre
// la paga.
/** Modelos que el servidor permite descubrir y registrar. */
@Component
public class DiscoveryAllowlist {
  /** Prefijo que Gemini antepone a sus ids. */
  private static final String MODELS_PREFIX = "models/";

  /** Sufijo de las variantes gratuitas de OpenRouter. */
  private static final String FREE_SUFFIX = ":free";

  /** Modelos permitidos, normalizados; vacío no filtra. */
  private final Set<String> allowedIds;

  /** @param allowedModels ids permitidos; vacío ofrece el catálogo entero */
  public DiscoveryAllowlist(@Value("${llm.providers.discovery.allowed-models:}") List<String> allowedModels) {
    this.allowedIds = allowedModels.stream()
        .filter(id -> id != null && !id.isBlank())
        .map(DiscoveryAllowlist::normalized)
        .collect(Collectors.toUnmodifiableSet());
  }

  /** @param modelId id que publica el proveedor
   * @return {@code true} si no hay lista o el modelo está en ella */
  public boolean allowed(String modelId) {
    if (allowedIds.isEmpty()) {
      return true;
    }
    if (modelId == null) {
      return false;
    }
    String id = normalized(modelId);
    return allowedIds.contains(id)
        || id.endsWith(FREE_SUFFIX) && allowedIds.contains(id.substring(0, id.length() - FREE_SUFFIX.length()));
  }

  /** Sin {@code models/} y en minúsculas; el {@code :free} se conserva.
   * @param modelId id del modelo
   * @return el id comparable */
  static String normalized(String modelId) {
    String id = modelId.trim().toLowerCase(Locale.ROOT);
    return id.startsWith(MODELS_PREFIX) ? id.substring(MODELS_PREFIX.length()) : id;
  }
}
