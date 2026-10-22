package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuración del copiloto de autoría ({@code llm.authoring.*}): cuántos
 * trabajos corren por cohorte, cuánto dura una llamada al Gateway y cómo se
 * reintenta el trabajo durable.
 */
@Component
@ConfigurationProperties(prefix = "llm.authoring")
public class AuthoringJobProperties {
  /** Trabajos simultáneos por cohorte, por defecto. */
  private static final int DEFAULT_MAX_CONCURRENT_JOBS_PER_COHORT = 3;
  /** Duración máxima de una invocación al Gateway, por defecto. */
  private static final Duration DEFAULT_OPERATION_TIMEOUT = Duration.ofMinutes(2);
  /** Intentos totales por pedido, por defecto (inicial incluido). */
  private static final int DEFAULT_MAX_RETRIES = 3;
  /** Espera tras el primer fallo, por defecto. */
  private static final Duration DEFAULT_RETRY_BACKOFF_BASE = Duration.ofSeconds(1);
  /** Espera máxima entre reintentos, por defecto. */
  private static final Duration DEFAULT_RETRY_BACKOFF_MAX = Duration.ofSeconds(30);

  /** Trabajos de autoría que pueden estar GENERATING a la vez en una cohorte. */
  private int maxConcurrentJobsPerCohort = DEFAULT_MAX_CONCURRENT_JOBS_PER_COHORT;
  /** Tiempo máximo de una invocación al Gateway; no es el lease del trabajo. */
  private Duration operationTimeout = DEFAULT_OPERATION_TIMEOUT;
  /**
   * Presupuesto de intentos totales del trabajo (inicial incluido), fijado en
   * tres por la decisión del plan. Aunque la clave se llame {@code max-retries},
   * su valor es el total de intentos para no multiplicar reintentos con el
   * Gateway.
   */
  private int maxRetries = DEFAULT_MAX_RETRIES;
  /** Espera base del backoff exponencial. */
  private Duration retryBackoffBase = DEFAULT_RETRY_BACKOFF_BASE;
  /** Tope del backoff exponencial. */
  private Duration retryBackoffMax = DEFAULT_RETRY_BACKOFF_MAX;
  /** Si el backoff suma un jitter aleatorio acotado. */
  private boolean retryJitter = true;

  /** @return trabajos simultáneos permitidos por cohorte */
  public int getMaxConcurrentJobsPerCohort() {
    return maxConcurrentJobsPerCohort;
  }

  /** @param v trabajos simultáneos permitidos por cohorte */
  public void setMaxConcurrentJobsPerCohort(int v) {
    this.maxConcurrentJobsPerCohort = v;
  }

  /** @return duración máxima de una invocación al Gateway */
  public Duration getOperationTimeout() {
    return operationTimeout;
  }

  /** @param v duración máxima de una invocación al Gateway */
  public void setOperationTimeout(Duration v) {
    this.operationTimeout = v;
  }

  /** @return intentos totales configurados (inicial incluido) */
  public int getMaxRetries() {
    return maxRetries;
  }

  /** @param v intentos totales configurados (inicial incluido) */
  public void setMaxRetries(int v) {
    this.maxRetries = v;
  }

  /**
   * Alias explícito de {@link #getMaxRetries()}.
   * @return intentos totales por pedido, inicial incluido
   */
  public int maxAttempts() {
    return maxRetries;
  }

  /** @return espera base del backoff exponencial */
  public Duration getRetryBackoffBase() {
    return retryBackoffBase;
  }

  /** @param v espera base del backoff exponencial */
  public void setRetryBackoffBase(Duration v) {
    this.retryBackoffBase = v;
  }

  /** @return tope del backoff exponencial */
  public Duration getRetryBackoffMax() {
    return retryBackoffMax;
  }

  /** @param v tope del backoff exponencial */
  public void setRetryBackoffMax(Duration v) {
    this.retryBackoffMax = v;
  }

  /** @return true si el backoff suma jitter aleatorio acotado */
  public boolean isRetryJitter() {
    return retryJitter;
  }

  /** @param v true si el backoff suma jitter aleatorio acotado */
  public void setRetryJitter(boolean v) {
    this.retryJitter = v;
  }
}
