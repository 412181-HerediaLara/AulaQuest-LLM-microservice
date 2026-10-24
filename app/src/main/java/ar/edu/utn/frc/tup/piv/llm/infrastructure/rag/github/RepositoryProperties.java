package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** @param apiBaseUrl URL base de la API
 * @param token token de lectura, o vacío
 * @param maxFiles máximo de archivos
 * @param maxTextBytes máximo de texto
 * @param maxFileBytes máximo por archivo
 * @param maxDepth profundidad máxima
 * @param indexSourceCode {@code true} para indexar código fuente del repositorio
 * @param timeout timeout de cada request */
@ConfigurationProperties(prefix = "llm.rag.repository")
public record RepositoryProperties(
    @DefaultValue("https://api.github.com") String apiBaseUrl,
    @DefaultValue("") String token,
    @DefaultValue("200") int maxFiles,
    @DefaultValue("10485760") long maxTextBytes,
    @DefaultValue("5242880") long maxFileBytes,
    @DefaultValue("10") int maxDepth,
    @DefaultValue("false") boolean indexSourceCode,
    @DefaultValue("30s") Duration timeout) {

  /** Timeout de cada request, en segundos. */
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

  @Override
  public String toString() {
    return "RepositoryProperties[apiBaseUrl=" + apiBaseUrl
        + ", token=" + (hasToken() ? "***" : "")
        + ", maxFiles=" + maxFiles
        + ", maxTextBytes=" + maxTextBytes
        + ", maxFileBytes=" + maxFileBytes
        + ", maxDepth=" + maxDepth
        + ", indexSourceCode=" + indexSourceCode
        + ", timeout=" + timeout + "]";
  }
}
