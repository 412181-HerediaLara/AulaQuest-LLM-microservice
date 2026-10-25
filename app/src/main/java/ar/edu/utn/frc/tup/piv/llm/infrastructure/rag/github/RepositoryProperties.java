package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.github;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RepositoryLimits;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuración del origen REPOSITORY (GitHub). */
@ConfigurationProperties(prefix = "llm.rag.repository")
public final class RepositoryProperties {

  /** URL base por defecto de la API. */
  private static final String DEFAULT_BASE_URL = "https://api.github.com";

  /** Máximo de archivos por defecto. */
  private static final int DEFAULT_MAX_FILES = 200;

  /** Máximo de texto por defecto. */
  private static final long DEFAULT_MAX_TEXT_BYTES = 10_485_760L;

  /** Máximo por archivo por defecto. */
  private static final long DEFAULT_MAX_FILE_BYTES = 5_242_880L;

  /** Profundidad máxima por defecto. */
  private static final int DEFAULT_MAX_DEPTH = 10;

  /** Timeout por defecto, en segundos. */
  private static final int DEFAULT_TIMEOUT_SECONDS = 30;

  /** URL base de la API. */
  private String baseUrl;

  /** Token de lectura, vacío para repositorios públicos. */
  private String readToken = "";

  /** Máximo de archivos. */
  private int fileLimit = DEFAULT_MAX_FILES;

  /** Máximo de texto extraído. */
  private long textByteLimit = DEFAULT_MAX_TEXT_BYTES;

  /** Máximo por archivo. */
  private long fileByteLimit = DEFAULT_MAX_FILE_BYTES;

  /** Profundidad máxima. */
  private int depthLimit = DEFAULT_MAX_DEPTH;

  /** Si se indexa código fuente. */
  private boolean indexCode;

  /** Timeout de cada request. */
  private Duration requestTimeout = Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS);

  /** Crea la configuración con sus valores por defecto. */
  public RepositoryProperties() {
    this.baseUrl = DEFAULT_BASE_URL;
  }

  /** @return URL base de la API */
  public String apiBaseUrl() {
    return baseUrl;
  }

  /** @param value URL base de la API */
  public void setApiBaseUrl(String value) {
    this.baseUrl = value;
  }

  /** @return token de lectura */
  public String token() {
    return readToken;
  }

  /** @param value token de lectura */
  public void setToken(String value) {
    this.readToken = value;
  }

  /** @return máximo de archivos */
  public int maxFiles() {
    return fileLimit;
  }

  /** @param value máximo de archivos */
  public void setMaxFiles(int value) {
    this.fileLimit = value;
  }

  /** @return máximo de texto */
  public long maxTextBytes() {
    return textByteLimit;
  }

  /** @param value máximo de texto */
  public void setMaxTextBytes(long value) {
    this.textByteLimit = value;
  }

  /** @return máximo por archivo */
  public long maxFileBytes() {
    return fileByteLimit;
  }

  /** @param value máximo por archivo */
  public void setMaxFileBytes(long value) {
    this.fileByteLimit = value;
  }

  /** @return profundidad máxima */
  public int maxDepth() {
    return depthLimit;
  }

  /** @param value profundidad máxima */
  public void setMaxDepth(int value) {
    this.depthLimit = value;
  }

  /** @return si indexa código fuente */
  public boolean indexSourceCode() {
    return indexCode;
  }

  /** @param value si indexa código fuente */
  public void setIndexSourceCode(boolean value) {
    this.indexCode = value;
  }

  /** @return timeout por request */
  public Duration timeout() {
    return requestTimeout;
  }

  /** @param value timeout por request */
  public void setTimeout(Duration value) {
    this.requestTimeout = value;
  }

  /** @return la URL base sin barra final */
  public String normalizedBaseUrl() {
    String value = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim();
    while (value.endsWith("/")) {
      value = value.substring(0, value.length() - 1);
    }
    return value;
  }

  /** @return {@code true} si hay un token configurado */
  public boolean hasToken() {
    return readToken != null && !readToken.isBlank();
  }

  /** @return los límites de extracción configurados */
  public RepositoryLimits limits() {
    return new RepositoryLimits(fileLimit, textByteLimit, fileByteLimit, depthLimit);
  }

  /** @return el timeout configurado, o 30 segundos por defecto */
  public Duration effectiveTimeout() {
    return requestTimeout == null || requestTimeout.isNegative() || requestTimeout.isZero()
        ? Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS) : requestTimeout;
  }

  @Override
  public String toString() {
    return "RepositoryProperties[apiBaseUrl=" + baseUrl
        + ", token=" + (hasToken() ? "***" : "")
        + ", maxFiles=" + fileLimit
        + ", maxTextBytes=" + textByteLimit
        + ", maxFileBytes=" + fileByteLimit
        + ", maxDepth=" + depthLimit
        + ", indexSourceCode=" + indexCode
        + ", timeout=" + requestTimeout + "]";
  }
}
