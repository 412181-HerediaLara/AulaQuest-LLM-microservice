package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService.ConnectionResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

// La pantalla de Modelos LLM prueba cada credencial guardada al cargar: sin
// caché, recargar dentro del minuto martilla al proveedor (y antes chocaba con
// el tope por usuario y vaciaba el selector). El resultado de una credencial
// guardada vale un minuto; rotar o editar la key lo invalida.
/** Último resultado de "Probar conexión" por credencial guardada y lista de
 * modelos permitidos en el descubrimiento. */
@Component
public class ConnectionTestResults {
  /** Cuánto vale el resultado de una credencial guardada. */
  static final Duration TTL = Duration.ofMinutes(1);

  /** Prefijo que Gemini antepone a sus ids. */
  private static final String MODELS_PREFIX = "models/";

  /** Sufijo de las variantes gratuitas de OpenRouter. */
  private static final String FREE_SUFFIX = ":free";

  /** Último resultado de cada credencial. */
  private final Map<UUID, Entry> cache = new ConcurrentHashMap<>();

  /** Modelos permitidos, normalizados; vacío no filtra. */
  private final Set<String> allowedIds;

  /** Reloj UTC. */
  private final Clock clock;

  /** @param allowedModels ids permitidos; vacío ofrece el catálogo entero
   * @param clockParam reloj UTC */
  public ConnectionTestResults(
      @Value("${llm.providers.discovery.allowed-models:}") List<String> allowedModels, Clock clockParam) {
    this.allowedIds = allowedModels.stream()
        .filter(id -> id != null && !id.isBlank())
        .map(ConnectionTestResults::normalized)
        .collect(Collectors.toUnmodifiableSet());
    this.clock = clockParam;
  }

  /** @param credential credencial guardada
   * @param probe prueba real contra el proveedor
   * @return el resultado de hace menos de un minuto, o el de una prueba nueva */
  public ConnectionResult cached(UUID credential, Supplier<ConnectionResult> probe) {
    Instant now = clock.instant();
    Entry hit = cache.get(credential);
    if (hit != null && now.isBefore(hit.at().plus(TTL))) {
      return hit.result();
    }
    ConnectionResult fresh = probe.get();
    cache.put(credential, new Entry(now, fresh));
    return fresh;
  }

  /** Olvida el resultado: la próxima prueba usa la key o la configuración nueva.
   * @param credential credencial rotada, editada o quitada */
  public void invalidate(UUID credential) {
    cache.remove(credential);
  }

  /** @param modelId id que publica el proveedor
   * @return {@code true} si no hay lista o el modelo está en ella */
  public boolean allowed(String modelId) {
    return allowedIds.isEmpty() || modelId != null && allowedIds.contains(normalized(modelId));
  }

  /** Sin {@code models/}, sin {@code :free} y en minúsculas.
   * @param modelId id del modelo
   * @return el id comparable */
  static String normalized(String modelId) {
    String id = modelId.trim().toLowerCase(Locale.ROOT);
    if (id.startsWith(MODELS_PREFIX)) {
      id = id.substring(MODELS_PREFIX.length());
    }
    if (id.endsWith(FREE_SUFFIX)) {
      id = id.substring(0, id.length() - FREE_SUFFIX.length());
    }
    return id;
  }

  /** Resultado y cuándo se obtuvo.
   * @param at cuándo se probó
   * @param result lo que respondió el proveedor */
  private record Entry(Instant at, ConnectionResult result) { }
}
