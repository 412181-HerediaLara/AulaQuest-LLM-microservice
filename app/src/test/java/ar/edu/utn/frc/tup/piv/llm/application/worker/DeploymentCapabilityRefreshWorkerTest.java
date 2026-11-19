package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort.DeploymentRef;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeploymentCapabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeploymentCapabilityService.CertificationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeploymentCapabilityService.Failure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DeploymentCapabilityRefreshWorkerTest {
  private static final int BATCH_SIZE = 2;
  private static final long BACKOFF_MS = 60_000L;
  private static final long REFRESH_AFTER_MS = 86_400_000L;
  private static final Instant NOW = Instant.parse("2026-10-22T05:30:00Z");

  private DeploymentCapabilityPort deployments;
  private DeploymentCapabilityService certification;
  private MutableClock clock;
  private DeploymentCapabilityRefreshWorker worker;

  private final DeploymentRef first =
      new DeploymentRef(UUID.randomUUID(), "openai-compatible", "model-a", "v1", UUID.randomUUID());
  private final DeploymentRef skipped =
      new DeploymentRef(UUID.randomUUID(), "anthropic", "model-b", "v1", UUID.randomUUID());
  private final DeploymentRef failed =
      new DeploymentRef(UUID.randomUUID(), "gemini", "model-c", "v1", UUID.randomUUID());

  @BeforeEach
  void setUp() {
    deployments = mock(DeploymentCapabilityPort.class);
    certification = mock(DeploymentCapabilityService.class);
    clock = new MutableClock(NOW);
    worker = new DeploymentCapabilityRefreshWorker(deployments, certification, BATCH_SIZE,
        BACKOFF_MS, REFRESH_AFTER_MS, clock);
  }

  @AfterEach
  void tearDown() {
    worker.stop();
  }

  private CertificationOutcome outcome() {
    return new CertificationOutcome(List.of(first.id()), List.of(skipped.id()),
        List.of(new Failure(failed.id(), failed.providerKey(), failed.modelId(),
            new ProviderException("MODEL_DISCOVERY_FAILED", "boom", null))));
  }

  @Test
  void recertifiesStaleSnapshots() {
    when(deployments.findUncertified(eq(BATCH_SIZE), anyCollection(), any(Instant.class)))
        .thenReturn(List.of());
    when(certification.certifyAll(any()))
        .thenReturn(new CertificationOutcome(List.of(), List.of(), List.of()));

    worker.refreshOnce();

    var staleBefore = ArgumentCaptor.forClass(Instant.class);
    verify(deployments).findUncertified(eq(BATCH_SIZE), anyCollection(), staleBefore.capture());
    assertThat(staleBefore.getValue()).isEqualTo(NOW.minusMillis(REFRESH_AFTER_MS));
  }

  @Test
  void certifiesTheCandidatesThePortReturns() {
    when(deployments.findUncertified(eq(BATCH_SIZE), anyCollection(), any(Instant.class)))
        .thenReturn(List.of(first, skipped, failed));
    when(certification.certifyAll(any())).thenReturn(outcome());

    var result = worker.refreshOnce();

    assertThat(result.certified()).containsExactly(first.id());
    @SuppressWarnings("unchecked")
    ArgumentCaptor<List<DeploymentRef>> captor = ArgumentCaptor.forClass(List.class);
    verify(certification).certifyAll(captor.capture());
    assertThat(captor.getValue()).containsExactly(first, skipped, failed);
  }

  @Test
  void excludesDeploymentsUnderBackoffFromTheNextQuery() {
    when(deployments.findUncertified(eq(BATCH_SIZE), anyCollection(), any(Instant.class)))
        .thenReturn(List.of(first, skipped, failed));
    when(certification.certifyAll(any()))
        .thenReturn(outcome())
        .thenReturn(new CertificationOutcome(List.of(), List.of(), List.of()));

    worker.refreshOnce();
    worker.refreshOnce();

    @SuppressWarnings("unchecked")
    ArgumentCaptor<java.util.Collection<UUID>> captor = ArgumentCaptor.forClass(
        java.util.Collection.class);
    verify(deployments, org.mockito.Mockito.times(2))
        .findUncertified(eq(BATCH_SIZE), captor.capture(), any(Instant.class));
    assertThat(captor.getAllValues().get(0)).isEmpty();
    assertThat(captor.getAllValues().get(1)).containsExactlyInAnyOrder(skipped.id(), failed.id());
  }

  @Test
  void retriesADeploymentOnceTheBackoffExpires() {
    when(deployments.findUncertified(eq(BATCH_SIZE), anyCollection(), any(Instant.class)))
        .thenReturn(List.of(skipped));
    when(certification.certifyAll(any()))
        .thenReturn(new CertificationOutcome(List.of(), List.of(skipped.id()), List.of()))
        .thenReturn(new CertificationOutcome(List.of(skipped.id()), List.of(), List.of()));

    worker.refreshOnce();
    clock.advance(Duration.ofMillis(BACKOFF_MS));
    worker.refreshOnce();

    @SuppressWarnings("unchecked")
    ArgumentCaptor<java.util.Collection<UUID>> captor = ArgumentCaptor.forClass(
        java.util.Collection.class);
    verify(deployments, org.mockito.Mockito.times(2))
        .findUncertified(eq(BATCH_SIZE), captor.capture(), any(Instant.class));
    assertThat(captor.getAllValues().get(1)).isEmpty();
  }

  @Test
  void aManualSnapshotThatTheProviderStillDoesNotPublishIsNeverDeleted() {
    var manual = new DeploymentRef(UUID.randomUUID(), "opencode-go", "model-m", "v1",
        UUID.randomUUID(), "MANUAL");
    when(deployments.findUncertified(eq(BATCH_SIZE), anyCollection(), any(Instant.class)))
        .thenReturn(List.of(manual));
    when(certification.certifyAll(any()))
        .thenReturn(new CertificationOutcome(List.of(), List.of(manual.id()), List.of()));

    worker.refreshOnce();
    clock.advance(Duration.ofMillis(BACKOFF_MS));
    worker.refreshOnce();

    verify(deployments, org.mockito.Mockito.never()).clearSnapshot(any());
    verify(deployments, org.mockito.Mockito.never()).mergeSnapshot(any(), any());
    verify(certification, org.mockito.Mockito.times(2)).certifyAll(List.of(manual));
  }

  @Test
  void theScheduledTickLeavesTheWorkOnItsOwnLane() {
    when(deployments.findUncertified(eq(BATCH_SIZE), anyCollection(), any(Instant.class)))
        .thenReturn(List.of(first));
    when(certification.certifyAll(any()))
        .thenReturn(new CertificationOutcome(List.of(first.id()), List.of(), List.of()));

    worker.tick();

    verify(certification, timeout(5000)).certifyAll(any());
  }

  /** Clock the test can advance without waiting for real backoff. */
  private static final class MutableClock extends Clock {
    private Instant now;

    MutableClock(Instant start) {
      super();
      this.now = start;
    }

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
