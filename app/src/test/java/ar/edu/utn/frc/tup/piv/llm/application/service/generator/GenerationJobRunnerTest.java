package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DraftProducerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationRequestStore;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InsufficientMaterialException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RetryPolicy;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class GenerationJobRunnerTest {

  private static final RetryPolicy POLICY =
      new RetryPolicy(3, Duration.ofSeconds(30), Duration.ofMinutes(10));

  private final GenerationRequestStore store = mock(GenerationRequestStore.class);
  private final DraftProducerPort producer = mock(DraftProducerPort.class);
  private final GenerationJobRunner runner = new GenerationJobRunner(store, producer, POLICY, ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.rows());

  private GenerationRequest claimed(int attempts) {
    var request = GenerationFixtures.request(GenerationStatus.GENERATING, attempts);
    when(store.claimNext(POLICY.maxRunning())).thenReturn(Optional.of(request));
    return request;
  }

  @Test
  void withNothingToDoItDoesNothing() {
    when(store.claimNext(POLICY.maxRunning())).thenReturn(Optional.empty());

    assertThat(runner.runNext()).isFalse();
    verifyNoInteractions(producer);
  }

  @Test
  void aRequestThatIsProducedIsLeftReady() {
    var request = claimed(1);

    assertThat(runner.runNext()).isTrue();

    var order = inOrder(producer, store);
    order.verify(producer).produce(request);
    order.verify(store).markReady(request.id(), request.state().attempts());
    verify(store, never()).fail(eq(request.id()), anyInt(), anyString(), anyString());
  }

  @Test
  void aResultThatAnotherAttemptAlreadyReplacedIsDiscardedWithoutFailing() {
    var request = claimed(1);
    when(store.markReady(request.id(), 1)).thenReturn(false);

    assertThat(runner.runNext()).isTrue();

    verify(store, never()).fail(eq(request.id()), anyInt(), anyString(), anyString());
  }

  @Test
  void aResultThatIsAppliedIsNotReportedAsLost() {
    var request = claimed(1);
    when(store.markReady(request.id(), 1)).thenReturn(true);

    assertThat(runner.runNext()).isTrue();

    verify(store).markReady(request.id(), 1);
  }

  @Test
  void aFailureWithAttemptsLeftSendsTheRequestBackToPendingAfterAWait() {
    var request = claimed(1);
    doThrow(new IllegalStateException("el proveedor no respondió")).when(producer).produce(request);

    runner.runNext();

    verify(store)
        .retryLater(
            request.id(), request.state().attempts(), Duration.ofSeconds(30), GenerationJobRunner.GENERATION_FAILED);
    verify(store, never()).markReady(request.id(), request.state().attempts());
  }

  @Test
  void theWaitGrowsWithEachAttempt() {
    var request = claimed(2);
    doThrow(new IllegalStateException("boom")).when(producer).produce(request);

    runner.runNext();

    verify(store)
        .retryLater(
            request.id(), request.state().attempts(), Duration.ofSeconds(60), GenerationJobRunner.GENERATION_FAILED);
  }

  @Test
  void whenTheAttemptsAreExhaustedTheRequestFailsWithAGenericReason() {
    var request = claimed(3);
    doThrow(new IllegalStateException("clave sk-secreta rechazada")).when(producer).produce(request);

    runner.runNext();

    var detail = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(store).fail(eq(request.id()), anyInt(), eq(GenerationJobRunner.GENERATION_FAILED), detail.capture());
    assertThat(detail.getValue()).doesNotContain("sk-secreta").contains("identificador del pedido");
    verify(store, never())
        .retryLater(
            request.id(), request.state().attempts(), Duration.ofSeconds(120), GenerationJobRunner.GENERATION_FAILED);
  }

  @Test
  void insufficientMaterialFailsRightAwayWithoutRetrying() {
    var request = claimed(1);
    doThrow(new InsufficientMaterialException(5, 2)).when(producer).produce(request);

    runner.runNext();

    verify(store).fail(eq(request.id()), anyInt(), eq(GenerationJobRunner.INSUFFICIENT_MATERIAL), anyString());
    verify(store, never()).retryLater(eq(request.id()), anyInt(), org.mockito.ArgumentMatchers.any(), anyString());
  }

  @Test
  void anInvalidRequestFailsRightAwayWithItsReason() {
    var request = claimed(1);
    doThrow(new InvalidGenerationRequestException(List.of("El documento ya no está disponible")))
        .when(producer)
        .produce(request);

    runner.runNext();

    verify(store)
        .fail(
            request.id(),
            request.state().attempts(),
            GenerationJobRunner.INVALID_REQUEST,
            "El documento ya no está disponible");
  }

  @Test
  void aVeryLongReasonIsTruncated() {
    var request = claimed(1);
    doThrow(new InvalidGenerationRequestException(List.of("x".repeat(1_000)))).when(producer).produce(request);

    runner.runNext();

    var detail = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(store).fail(eq(request.id()), anyInt(), eq(GenerationJobRunner.INVALID_REQUEST), detail.capture());
    assertThat(detail.getValue()).hasSize(300);
  }

  @Test
  void aReasonlessDomainFailureGetsTheGenericDetail() {
    var request = claimed(1);
    doThrow(new InvalidGenerationRequestException(List.of(" "))).when(producer).produce(request);

    runner.runNext();

    var detail = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(store).fail(eq(request.id()), anyInt(), eq(GenerationJobRunner.INVALID_REQUEST), detail.capture());
    assertThat(detail.getValue()).contains("identificador del pedido");
  }

  @Test
  void aRequestRetakenAfterExceedingTheAttemptsFailsWithoutProducingAgain() {
    var request = claimed(4);

    runner.runNext();

    verify(store).fail(eq(request.id()), anyInt(), eq(GenerationJobRunner.ATTEMPTS_EXHAUSTED), anyString());
    verifyNoInteractions(producer);
  }

  @Test
  void theTraceOfTheRequestIsInTheLogContextWhileProducingAndClearedAfter() {
    var request = claimed(1);
    var seen = new String[2];
    org.mockito.Mockito.doAnswer(
            call -> {
              seen[0] = MDC.get("requestId");
              seen[1] = MDC.get("traceparent");
              return null;
            })
        .when(producer)
        .produce(request);

    runner.runNext();

    assertThat(seen[0]).isEqualTo("req-1");
    assertThat(seen[1]).startsWith("00-");
    assertThat(MDC.get("requestId")).isNull();
    assertThat(MDC.get("traceparent")).isNull();
  }

  @Test
  void aRequestWithoutTraceStillRuns() {
    var base = GenerationFixtures.request(GenerationStatus.GENERATING, 1);
    var untraced =
        new GenerationRequest(
            base.id(), base.courseCohortId(), base.requestedBy(), base.spec(), base.state(),
            new GenerationRequest.Trace(null, null));
    when(store.claimNext(POLICY.maxRunning())).thenReturn(Optional.of(untraced));

    assertThat(runner.runNext()).isTrue();
    verify(store).markReady(untraced.id(), untraced.state().attempts());
  }
}
