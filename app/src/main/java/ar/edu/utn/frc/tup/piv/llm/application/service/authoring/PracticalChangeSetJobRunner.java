package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringRequestStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.RowOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFailureException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Processes ChangeSet requests one by one: claims, invokes the Gateway and
 * leaves READY, PENDING with backoff or FAILED. It never calls the model inside
 * the claim transaction (the claim is a separate store operation). */
@Service
public class PracticalChangeSetJobRunner {
  /** Code for a request that exhausted its attempts. */
  static final String ATTEMPTS_EXHAUSTED = "ATTEMPTS_EXHAUSTED";
  /** Unexpected failure code. */
  static final String AUTHORING_FAILED = "AUTHORING_FAILED";
  /** Detail for a request that exhausted its attempts. */
  private static final String EXHAUSTED_DETAIL =
      "The request did not finish within the allowed attempts";
  /** Generic detail without leaking the technical cause. */
  private static final String GENERIC_DETAIL =
      "ChangeSet generation failed; if it repeats, report the request identifier";
  /** Maximum attempt shift that fits a long. */
  private static final int MAX_SHIFT = 30;
  /** Jitter divisor: at most half of the backoff. */
  private static final long JITTER_DIVISOR = 2L;
  /** Worker logger. */
  private static final Logger LOG = LoggerFactory.getLogger(PracticalChangeSetJobRunner.class);

  /** Request queue. */
  private final AuthoringRequestStore store;
  /** ChangeSet producer. */
  private final AuthoringChangeSetProducer producer;
  /** Limits and retries. */
  private final AuthoringJobProperties properties;
  /** Jitter source, injectable in tests. */
  private final RandomGenerator random;
  /** Organization of each request while it runs. */
  private final RowOrganizationScope rows;

  /**
   * @param storeParam request queue
   * @param producerParam ChangeSet producer
   * @param propertiesParam limits and retries
   * @param rowsParam organization of each request
   */
  @Autowired
  public PracticalChangeSetJobRunner(
      AuthoringRequestStore storeParam,
      AuthoringChangeSetProducer producerParam,
      AuthoringJobProperties propertiesParam,
      RowOrganizationScope rowsParam) {
    this(storeParam, producerParam, propertiesParam, rowsParam, new SecureRandom());
  }

  // Package constructor for deterministic jitter tests.
  PracticalChangeSetJobRunner(
      AuthoringRequestStore storeParam,
      AuthoringChangeSetProducer producerParam,
      AuthoringJobProperties propertiesParam,
      RowOrganizationScope rowsParam,
      RandomGenerator randomParam) {
    this.store = storeParam;
    this.producer = producerParam;
    this.properties = propertiesParam;
    this.random = randomParam;
    this.rows = rowsParam;
  }

  /**
   * Claims and processes the oldest due request, if any.
   * @return whether a request was processed
   */
  public boolean runNext() {
    store.failExhausted(properties.maxAttempts());
    var claimed =
        store.claimNext(
            properties.getOperationTimeout().plusMinutes(1),
            properties.getMaxConcurrentJobsPerCohort(),
            properties.maxAttempts());
    claimed.ifPresent(this::processInItsOrganization);
    return claimed.isPresent();
  }

  // Runs on the scheduler thread: the model, key and budget belong to the
  // course's organization. Without it the request fails instead of retrying.
  private void processInItsOrganization(AuthoringRequest request) {
    try {
      rows.run(request.courseCohortId(), () -> process(request));
    } catch (OrganizationScopeUnavailableException e) {
      settled(request, store.fail(request.id(), request.attempts(), AUTHORING_FAILED, GENERIC_DETAIL));
    }
  }

  private void process(AuthoringRequest request) {
    putTrace(request);
    try {
      if (request.attempts() > properties.maxAttempts()) {
        settled(request, store.fail(request.id(), request.attempts(),
            ATTEMPTS_EXHAUSTED, EXHAUSTED_DETAIL));
        return;
      }
      produce(request);
    } finally {
      MDC.clear();
    }
  }

  private void produce(AuthoringRequest request) {
    try {
      var produced = producer.produce(request, properties.getOperationTimeout());
      settled(request,
          store.markReady(
              request.id(),
              request.attempts(),
              new AuthoringRequestStore.ReadyChangeSet(
                  produced.changeSet().schemaVersion(),
                  produced.contentJson(),
                  produced.contentSha256(),
                  produced.deploymentId(),
                  produced.provider(),
                  produced.modelId())));
    } catch (AuthoringFailureException failure) {
      settleFailure(request, failure);
    } catch (RuntimeException failure) {
      LOG.warn("Attempt {} failed for request {}", request.attempts(), request.id(), failure);
      settled(request,
          store.fail(request.id(), request.attempts(), AUTHORING_FAILED, GENERIC_DETAIL));
    }
  }

  private void settleFailure(AuthoringRequest request, AuthoringFailureException failure) {
    int attempts = request.attempts();
    if (failure.retryable() && attempts < properties.maxAttempts()) {
      settled(request,
          store.retryLater(
              request.id(), attempts, delayAfter(attempts), failure.code(), failure.detailSafe()));
      return;
    }
    String code = failure.retryable() ? ATTEMPTS_EXHAUSTED : failure.code();
    String detail = failure.retryable()
        ? EXHAUSTED_DETAIL + "; last failure " + failure.code() + ": " + failure.detailSafe()
        : failure.detailSafe();
    settled(request, store.fail(request.id(), attempts, code, detail));
  }

  /**
   * @param attempt attempt that just failed (1-based)
   * @return wait bounded by the maximum, with optional jitter
   */
  Duration delayAfter(int attempt) {
    Duration max = properties.getRetryBackoffMax();
    long factor = 1L << Math.min(Math.max(attempt - 1, 0), MAX_SHIFT);
    Duration base = properties.getRetryBackoffBase().multipliedBy(factor);
    Duration bounded = base.compareTo(max) > 0 ? max : base;
    if (!properties.isRetryJitter() || bounded.isZero()) {
      return bounded;
    }
    long millis = bounded.toMillis();
    long jitter = random.nextLong(millis / JITTER_DIVISOR + 1);
    Duration withJitter = bounded.plusMillis(jitter);
    return withJitter.compareTo(max) > 0 ? max : withJitter;
  }

  // If not applied, another attempt reclaimed the request and this
  // result is discarded.
  private static void settled(AuthoringRequest request, boolean applied) {
    if (!applied) {
      LOG.warn(
          "Authoring request {} no longer belongs to attempt {}",
          request.id(),
          request.attempts());
    }
  }

  private static void putTrace(AuthoringRequest request) {
    if (request.traceRequestId() != null) {
      MDC.put("requestId", request.traceRequestId());
    }
    if (request.traceparent() != null) {
      MDC.put("traceparent", request.traceparent());
    }
  }
}
