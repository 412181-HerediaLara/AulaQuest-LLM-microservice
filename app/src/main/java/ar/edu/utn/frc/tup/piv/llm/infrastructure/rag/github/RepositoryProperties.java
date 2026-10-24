package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Configuración del origen REPOSITORY (GitHub).
 * @param apiBaseUrl URL base de la API de GitHub
 * @param token token de lectura, vacío para repositorios públicos
 * @param maxFiles cantidad máxima de archivos indexables
 * @param maxTextBytes bytes máximos de texto por material
 * @param maxFileBytes bytes máximos por archivo
 * @param maxDepth profundidad máxima de directorios
 * @param timeout timeout de cada request */
@ConfigurationProperties(prefix = "llm.rag.repository")
public record RepositoryProperties(
    @DefaultValue("https://api.github.com") String apiBaseUrl,
    @DefaultValue("") String token,
    @DefaultValue("200") int maxFiles,
    @DefaultValue("10485760") long maxTextBytes,
    @DefaultValue("5242880") long maxFileBytes,
    @DefaultValue("4") int maxDepth,
    @DefaultValue("30s") Duration timeout) {

  /** Timeout por defecto, en segundos. */
  private static final int DEFAULT_TIMEOUT_SECONDS = 30;

  /** @return la URL base sin barra final */
  public String normalizedBaseUrl() {
    String value = apiBaseUrl == null || apiBaseUrl.isBlank()
        ? "https://api.github.com" : apiBaseUrl.trim();
    while (value.endsWith("/")) {
      value = value.substring(0, value.length() - 1);
    }
    return value;
  }

  /** @return {@code true} si hay un token configurado */
  public boolean hasToken() {
    return token != null && !token.isBlank();
  }

  /** @return los límites de extracción configurados */
  public RepositoryLimits limits() {
    return new RepositoryLimits(maxFiles, maxTextBytes, maxFileBytes, maxDepth);
  }

  /** @return el timeout configurado, o 30 segundos por defecto */
  public Duration effectiveTimeout() {
    return timeout == null || timeout.isNegative() || timeout.isZero()
        ? Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS) : timeout;
  }
}
