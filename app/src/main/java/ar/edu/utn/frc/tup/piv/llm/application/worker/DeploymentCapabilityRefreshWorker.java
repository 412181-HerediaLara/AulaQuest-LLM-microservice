package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort.DeploymentRef;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeploymentCapabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeploymentCapabilityService.CertificationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeploymentCapabilityService.Failure;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.MDC;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Certifies deployment context capabilities in the background.
 * Runs outside the request path, on its own lane, so a slow provider cannot
 * delay the shared scheduler. Multiple instances are safe: the JSONB merge is
 * idempotent. */
@Component
@ConditionalOnProperty(prefix = "llm.providers.capability-refresh", name = "enabled",
    havingValue = "true", matchIfMissing = true)
public class DeploymentCapabilityRefreshWorker {
  /** Worker lifecycle log. */
  private static final Logger LOG =
      LoggerFactory.getLogger(DeploymentCapabilityRefreshWorker.class);
  /** Candidate lookup and backoff exclusion. */
  private final DeploymentCapabilityPort deployments;
  /** Certification use case. */
  private final DeploymentCapabilityService certification;
  /** Time source for the backoff window. */
  private final Clock clock;
  /** Deployments per tick. */
  private final int batchSize;
  /** Backoff applied to a deployment after a skip or a failure. */
  private final long failureBackoffMs;
  /** Snapshots older than this are re-certified, so an alias that changes its
   * window does not keep a stale limit. */
  private final long refreshAfterMs;
  /** Deployments that must not be retried before the stored instant. */
  private final Map<UUID, Instant> retryAfter = new ConcurrentHashMap<>();
  /** Own thread lane: a provider call must not block the shared scheduler. */
  private final ExecutorService lane = Executors.newSingleThreadExecutor(
      Thread.ofPlatform().name("capability-refresh").daemon().factory());
  /** Whether the lane already holds a tick. */
  private final AtomicBoolean busy = new AtomicBoolean();

  /** @param deploymentsParam candidate lookup
   * @param certificationParam certification use case
   * @param batchSizeParam deployments per tick
   * @param failureBackoffMsParam backoff after a skip or a failure
   * @param refreshAfterMsParam age after which a snapshot is re-certified */
  @Autowired
  public DeploymentCapabilityRefreshWorker(
      DeploymentCapabilityPort deploymentsParam,
      DeploymentCapabilityService certificationParam,
      @Value("${llm.providers.capability-refresh.batch-size:5}") int batchSizeParam,
      @Value("${llm.providers.capability-refresh.failure-backoff-ms:1800000}")
      long failureBackoffMsParam,
      @Value("${llm.providers.capability-refresh.refresh-after-ms:86400000}")
      long refreshAfterMsParam) {
    this(deploymentsParam, certificationParam, batchSizeParam, failureBackoffMsParam,
        refreshAfterMsParam, Clock.systemUTC());
  }

  /** @param deploymentsParam candidate lookup
   * @param certificationParam certification use case
   * @param batchSizeParam deployments per tick
   * @param failureBackoffMsParam backoff after a skip or a failure
   * @param refreshAfterMsParam age after which a snapshot is re-certified
   * @param clockParam time source */
  public DeploymentCapabilityRefreshWorker(
      DeploymentCapabilityPort deploymentsParam,
      DeploymentCapabilityService certificationParam,
      int batchSizeParam,
      long failureBackoffMsParam,
      long refreshAfterMsParam,
      Clock clockParam) {
    this.deployments = deploymentsParam;
    this.certification = certificationParam;
    this.batchSize = batchSizeParam;
    this.failureBackoffMs = failureBackoffMsParam;
    this.refreshAfterMs = refreshAfterMsParam;
    this.clock = clockParam;
  }

  /** Hands one certification cycle to the lane when it is free. */
  @Scheduled(
      initialDelayString = "${llm.providers.capability-refresh.initial-delay-ms:30000}",
      fixedDelayString = "${llm.providers.capability-refresh.interval-ms:300000}")
  public void tick() {
    if (busy.compareAndSet(false, true)) {
      lane.execute(() -> {
        // Correlación propia del tick: el worker llama al proveedor sin un
        // request HTTP que herede traceparent, igual que CalibrationRunWorker.
        Map<String, String> previous = MDC.getCopyOfContextMap();
        MDC.clear();
        MDC.put(TraceContext.REQUEST_ID_MDC_KEY, UUID.randomUUID().toString());
        MDC.put(TraceContext.TRACEPARENT_MDC_KEY, TraceContext.newRoot());
        try {
          refreshOnce();
        } catch (RuntimeException failure) {
          LOG.warn("Certificación de capabilities pospuesta [motivo={}]",
              failure.getClass().getSimpleName());
        } finally {
          if (previous == null) {
            MDC.clear();
          } else {
            MDC.setContextMap(previous);
          }
          busy.set(false);
        }
      });
    }
  }

  /** Certifies one bounded batch, skipping deployments still under backoff.
   * @return outcome of the processed batch */
  public CertificationOutcome refreshOnce() {
    Instant now = Instant.now(clock);
    retryAfter.entrySet().removeIf(entry -> !entry.getValue().isAfter(now));
    Instant staleBefore = now.minusMillis(refreshAfterMs);
    List<DeploymentRef> batch = deployments.findUncertified(batchSize,
        Set.copyOf(retryAfter.keySet()), staleBefore);
    CertificationOutcome outcome = certification.certifyAll(batch);
    Instant retryAt = now.plusMillis(failureBackoffMs);
    for (Failure failure : outcome.failed()) {
      retryAfter.put(failure.deploymentId(), retryAt);
      LOG.warn("No se pudo certificar el deployment [deploymentId={},providerKey={},modelId={}]",
          failure.deploymentId(), failure.providerKey(), failure.modelId());
    }
    for (UUID skipped : outcome.skipped()) {
      retryAfter.put(skipped, retryAt);
    }
    LOG.info("Certificación de capabilities completada [certified={},skipped={},failed={}]",
        outcome.certified().size(), outcome.skipped().size(), outcome.failed().size());
    return outcome;
  }

  /** Stops the worker lane when the service shuts down. */
  @PreDestroy
  public void stop() {
    lane.shutdownNow();
  }
}
