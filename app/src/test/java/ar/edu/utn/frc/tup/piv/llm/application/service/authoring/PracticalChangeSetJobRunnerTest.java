package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringRequestStore;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringFailureException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PracticalChangeSetJobRunnerTest {
  private final AuthoringRequestStore store = mock(AuthoringRequestStore.class);
  private final AuthoringChangeSetProducer producer = mock(AuthoringChangeSetProducer.class);
  private final RandomGenerator random = mock(RandomGenerator.class);
  private final AuthoringJobProperties properties = new AuthoringJobProperties();
  private final UUID id = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    properties.setMaxConcurrentJobsPerCohort(3);
    properties.setOperationTimeout(Duration.ofSeconds(30));
    properties.setMaxRetries(3);
    properties.setRetryBackoffBase(Duration.ofSeconds(1));
    properties.setRetryBackoffMax(Duration.ofSeconds(4));
    properties.setRetryJitter(true);
    when(random.nextLong(anyLong())).thenReturn(0L);
  }

  @Test
  void marksReadyWithTheValidatedChangeSet() {
    var request = request(1);
    when(store.claimNext(any(), eq(3), eq(3))).thenReturn(Optional.of(request));
    when(producer.produce(eq(request), any()))
        .thenReturn(
            new AuthoringChangeSetProducer.Produced(
                changeSet(), "{}", "sha", UUID.randomUUID(), "fake", "model"));
    when(store.markReady(any(), anyInt(), any())).thenReturn(true);

    assertThat(new PracticalChangeSetJobRunner(store, producer, properties, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows(), random).runNext()).isTrue();

    verify(store).failExhausted(3);
    var ready = ArgumentCaptor.forClass(AuthoringRequestStore.ReadyChangeSet.class);
    verify(store).markReady(eq(id), eq(1), ready.capture());
    assertThat(ready.getValue().schemaVersion()).isEqualTo(1);
    assertThat(ready.getValue().contentJson()).isEqualTo("{}");
    assertThat(ready.getValue().contentSha256()).isEqualTo("sha");
    assertThat(ready.getValue().provider()).isEqualTo("fake");
    assertThat(ready.getValue().modelId()).isEqualTo("model");
  }

  @Test
  void retriesATransientFailureWithBoundedBackoff() {
    var request = request(1);
    when(store.claimNext(any(), eq(3), eq(3))).thenReturn(Optional.of(request));
    when(producer.produce(eq(request), any()))
        .thenThrow(new AuthoringFailureException("PROVIDER_UNAVAILABLE", "down", true));
    when(store.retryLater(any(), anyInt(), any(), any(), any())).thenReturn(true);

    var runner = new PracticalChangeSetJobRunner(store, producer, properties, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows(), random);
    runner.runNext();

    verify(store).retryLater(eq(id), eq(1), eq(Duration.ofSeconds(1)),
        eq("PROVIDER_UNAVAILABLE"), eq("down"));
    verify(store, never()).fail(any(), anyInt(), any(), any());
  }

  @Test
  void failsAfterTheThirdTotalAttempt() {
    var request = request(3);
    when(store.claimNext(any(), eq(3), eq(3))).thenReturn(Optional.of(request));
    when(producer.produce(eq(request), any()))
        .thenThrow(new AuthoringFailureException("PROVIDER_TIMEOUT", "timeout", true));
    when(store.fail(any(), anyInt(), any(), any())).thenReturn(true);

    new PracticalChangeSetJobRunner(store, producer, properties, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows(), random).runNext();

    verify(store).fail(eq(id), eq(3), eq("ATTEMPTS_EXHAUSTED"),
        eq("The request did not finish within the allowed attempts; last failure "
            + "PROVIDER_TIMEOUT: timeout"));
    verify(store, never()).retryLater(any(), anyInt(), any(), any(), any());
  }

  @Test
  void doesNotRetryPermanentFailures() {
    var request = request(1);
    when(store.claimNext(any(), eq(3), eq(3))).thenReturn(Optional.of(request));
    when(producer.produce(eq(request), any()))
        .thenThrow(new AuthoringFailureException("INVALID_CHANGE_SET", "invalid", false));
    when(store.fail(any(), anyInt(), any(), any())).thenReturn(true);

    new PracticalChangeSetJobRunner(store, producer, properties, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows(), random).runNext();

    verify(store).fail(eq(id), eq(1), eq("INVALID_CHANGE_SET"), eq("invalid"));
    verify(store, never()).retryLater(any(), anyInt(), any(), any(), any());
  }

  @Test
  void anExhaustedJobIsFailedBeforeItCanCallTheProviderAgain() {
    when(store.failExhausted(3)).thenReturn(1);
    when(store.claimNext(any(), eq(3), eq(3))).thenReturn(Optional.empty());

    assertThat(new PracticalChangeSetJobRunner(store, producer, properties, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows(), random).runNext()).isFalse();

    verify(store).failExhausted(3);
    verify(producer, never()).produce(any(), any());
  }

  @Test
  void aJobClaimedBeyondTheMaximumAttemptsFailsWithoutCallingTheProvider() {
    var request = request(4);
    when(store.claimNext(any(), eq(3), eq(3))).thenReturn(Optional.of(request));
    when(store.fail(any(), anyInt(), any(), any())).thenReturn(true);

    new PracticalChangeSetJobRunner(store, producer, properties, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows(), random).runNext();

    verify(store).fail(eq(id), eq(4), eq("ATTEMPTS_EXHAUSTED"), any());
    verify(producer, never()).produce(any(), any());
  }

  @Test
  void anUnexpectedErrorFailsTheJobWithTheGenericCode() {
    var request = request(1);
    when(store.claimNext(any(), eq(3), eq(3))).thenReturn(Optional.of(request));
    when(producer.produce(eq(request), any())).thenThrow(new IllegalStateException("boom"));
    when(store.fail(any(), anyInt(), any(), any())).thenReturn(true);

    new PracticalChangeSetJobRunner(store, producer, properties, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows(), random).runNext();

    verify(store).fail(eq(id), eq(1), eq("AUTHORING_FAILED"), any());
    verify(store, never()).retryLater(any(), anyInt(), any(), any(), any());
  }

  @Test
  void backoffWithoutJitterIsTheBoundedDelay() {
    properties.setRetryJitter(false);
    var runner = new PracticalChangeSetJobRunner(store, producer, properties, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows(), random);

    assertThat(runner.delayAfter(2)).isEqualTo(Duration.ofSeconds(2));
    assertThat(runner.delayAfter(10)).isEqualTo(Duration.ofSeconds(4));
  }

  @Test
  void backoffGrowsAndNeverExceedsTheConfiguredMaximum() {
    var runner = new PracticalChangeSetJobRunner(store, producer, properties, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows(), random);

    assertThat(runner.delayAfter(1)).isEqualTo(Duration.ofSeconds(1));
    assertThat(runner.delayAfter(2)).isEqualTo(Duration.ofSeconds(2));
    assertThat(runner.delayAfter(3)).isEqualTo(Duration.ofSeconds(4));
    assertThat(runner.delayAfter(10)).isEqualTo(Duration.ofSeconds(4));
  }

  @Test
  void backoffAddsDeterministicNonZeroJitterAndStillRespectsTheCap() {
    var runner = new PracticalChangeSetJobRunner(store, producer, properties, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows(), random);
    when(random.nextLong(501L)).thenReturn(500L);

    assertThat(runner.delayAfter(1)).isEqualTo(Duration.ofMillis(1_500));

    when(random.nextLong(2_001L)).thenReturn(2_000L);
    assertThat(runner.delayAfter(3)).isEqualTo(Duration.ofSeconds(4));
  }

  private AuthoringRequest request(int attempts) {
    Instant now = Instant.now();
    return new AuthoringRequest(
        id, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "key", "payload", "base",
        "snapshot", "instruction", List.of(), AuthoringStatus.GENERATING, attempts, now, now,
        now, UUID.randomUUID(), "req-1", "trace", null, now, now, null);
  }

  private AuthoringChangeSet changeSet() {
    return new AuthoringChangeSet(
        1, id, UUID.randomUUID(), UUID.randomUUID(), "base", "snapshot", "resumen", List.of());
  }
}
