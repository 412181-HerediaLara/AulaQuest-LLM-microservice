package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Authoring copilot configuration ({@code llm.authoring.*}): how many jobs run
 * per cohort, how long a Gateway call lasts and how the durable job is retried.
 */
@Component
@ConfigurationProperties(prefix = "llm.authoring")
public class AuthoringJobProperties {
  /** Concurrent jobs per cohort, by default. */
  private static final int DEFAULT_MAX_CONCURRENT_JOBS_PER_COHORT = 3;
  /** Maximum duration of one Gateway invocation, by default. */
  private static final Duration DEFAULT_OPERATION_TIMEOUT = Duration.ofMinutes(2);
  /** Total attempts per request, by default (initial attempt included). */
  private static final int DEFAULT_MAX_RETRIES = 3;
  /** Wait after the first failure, by default. */
  private static final Duration DEFAULT_RETRY_BACKOFF_BASE = Duration.ofSeconds(1);
  /** Maximum wait between retries, by default. */
  private static final Duration DEFAULT_RETRY_BACKOFF_MAX = Duration.ofSeconds(30);

  /** Authoring jobs that may be GENERATING at the same time in one cohort. */
  private int maxConcurrentJobsPerCohort;
  /** Maximum Gateway invocation time; it is not the job lease. */
  private Duration operationTimeout;
  /**
   * Total attempt budget for the job (initial attempt included), fixed at three
   * by the plan. Although the key is named {@code max-retries}, its value is
   * the total number of attempts so it does not multiply with Gateway retries.
   */
  private int maxRetries;
  /** Exponential backoff base wait. */
  private Duration retryBackoffBase;
  /** Exponential backoff cap. */
  private Duration retryBackoffMax;
  /** Whether the backoff adds bounded random jitter. */
  private boolean retryJitter;

  /** Binds {@code llm.authoring.*} with the plan defaults, overridable by setters. */
  public AuthoringJobProperties() {
    this.maxConcurrentJobsPerCohort = DEFAULT_MAX_CONCURRENT_JOBS_PER_COHORT;
    this.operationTimeout = DEFAULT_OPERATION_TIMEOUT;
    this.maxRetries = DEFAULT_MAX_RETRIES;
    this.retryBackoffBase = DEFAULT_RETRY_BACKOFF_BASE;
    this.retryBackoffMax = DEFAULT_RETRY_BACKOFF_MAX;
    this.retryJitter = true;
  }

  /** @return simultaneous jobs allowed per cohort */
  public int getMaxConcurrentJobsPerCohort() {
    return maxConcurrentJobsPerCohort;
  }

  /** @param v simultaneous jobs allowed per cohort */
  public void setMaxConcurrentJobsPerCohort(int v) {
    this.maxConcurrentJobsPerCohort = v;
  }

  /** @return maximum Gateway invocation duration */
  public Duration getOperationTimeout() {
    return operationTimeout;
  }

  /** @param v maximum Gateway invocation duration */
  public void setOperationTimeout(Duration v) {
    this.operationTimeout = v;
  }

  /** @return configured total attempts (initial attempt included) */
  public int getMaxRetries() {
    return maxRetries;
  }

  /** @param v configured total attempts (initial attempt included) */
  public void setMaxRetries(int v) {
    this.maxRetries = v;
  }

  /**
   * Explicit alias of {@link #getMaxRetries()}.
   * @return total attempts per request, initial attempt included
   */
  public int maxAttempts() {
    return maxRetries;
  }

  /** @return exponential backoff base wait */
  public Duration getRetryBackoffBase() {
    return retryBackoffBase;
  }

  /** @param v exponential backoff base wait */
  public void setRetryBackoffBase(Duration v) {
    this.retryBackoffBase = v;
  }

  /** @return exponential backoff cap */
  public Duration getRetryBackoffMax() {
    return retryBackoffMax;
  }

  /** @param v exponential backoff cap */
  public void setRetryBackoffMax(Duration v) {
    this.retryBackoffMax = v;
  }

  /** @return true when the backoff adds bounded random jitter */
  public boolean isRetryJitter() {
    return retryJitter;
  }

  /** @param v true when the backoff adds bounded random jitter */
  public void setRetryJitter(boolean v) {
    this.retryJitter = v;
  }
}
