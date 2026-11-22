package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CalibrationCallRecorder;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La llamada lógica de calibración queda en ai_call_log con su intento total, también en falla. */
class CalibrationProviderAdapterCallLogTest {
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final String PROVIDER = "openai-compatible";
  private static final String MODEL = "openai/gpt-oss-120b";

  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final CalibrationCallRecorder recorder = mock(CalibrationCallRecorder.class);

  private CalibrationProviderAdapter adapter(int maxRetries) {
    return new CalibrationProviderAdapter(gateway, mock(ProviderRegistry.class), credentials,
        new CalibrationProviderAdapter.Retries(maxRetries, Duration.ofMillis(1)), millis -> { },
        new CalibrationProviderAdapter.Collaborators(null, null, recorder));
  }

  private static CalibrationCredential copy() {
    return new CalibrationCredential(
        new CalibrationCredential.Identity(KEY, PROVIDER, "Groq tutor"),
        new CalibrationCredential.Secrets(null, null, "gsk_****"),
        new CalibrationCredential.Status(Map.of(), "ACTIVE", Instant.now()));
  }

  private static CalibrationProviderInvocation invocation() {
    return new CalibrationProviderInvocation(MODEL, "prompt", null, Duration.ofSeconds(5));
  }

  @Test
  void concurrentCallsAreEachRecordedOnceWithTheirOwnAttempts() throws Exception {
    var together = new java.util.concurrent.CountDownLatch(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenAnswer(call -> {
      together.countDown();
      together.await(5, java.util.concurrent.TimeUnit.SECONDS);
      return new ProviderReply("{}", 3, 2, "fp");
    });
    var adapter = adapter(3);

    try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
      var futures = java.util.stream.IntStream.range(0, 3)
          .mapToObj(index -> pool.submit(() -> adapter.invoke(DEPLOYMENT, copy(), invocation()))).toList();
      for (var future : futures) {
        future.get();
      }
    }

    verify(recorder, times(3)).record(eq(PROVIDER), eq(MODEL), result(3, 2, "OK", 1));
  }

  @Test
  void aSuccessfulCallIsRecordedOnceWithItsTokensAndOneAttempt() {
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    adapter(3).invoke(DEPLOYMENT, copy(), invocation());

    verify(recorder).record(eq(PROVIDER), eq(MODEL), result(3, 2, "OK", 1));
  }

  @Test
  void aTransientFailureThatIsRetriedAndThenSucceedsRecordsTwoAttempts() {
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(new ProviderException("PROVIDER_HTTP_429", "rate limited", null, ProviderFailure.http(429)))
        .thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    adapter(3).invoke(DEPLOYMENT, copy(), invocation());

    verify(recorder).record(eq(PROVIDER), eq(MODEL), result(3, 2, "OK", 2));
  }

  @Test
  void aCallThatFailsAfterAllRetriesIsRecordedWithCategoryAndEveryAttempt() {
    var failure = new ProviderException("PROVIDER_HTTP_429", "rate limited", null, ProviderFailure.http(429));
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenThrow(failure);

    assertThatThrownBy(() -> adapter(2).invoke(DEPLOYMENT, copy(), invocation()))
        .isSameAs(failure);

    verify(gateway, times(3)).invoke(eq(DEPLOYMENT), any(), any());
    verify(recorder).record(eq(PROVIDER), eq(MODEL), result(0, 0, failure.category().name(), 3));
  }

  @Test
  void aDeterministicFailureIsRecordedAtOnceWithoutRetries() {
    var failure = new ProviderException("DETERMINISTIC", "rejected", null,
        ProviderFailure.of(ProviderFailureCategory.INVALID_REQUEST));
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenThrow(failure);

    assertThatThrownBy(() -> adapter(3).invoke(DEPLOYMENT, copy(), invocation()))
        .isSameAs(failure);

    verify(gateway, times(1)).invoke(eq(DEPLOYMENT), any(), any());
    verify(recorder).record(eq(PROVIDER), eq(MODEL),
        result(0, 0, ProviderFailureCategory.INVALID_REQUEST.name(), 1));
  }

  private static CalibrationCallRecorder.Result result(int input, int output, String outcome, int attempts) {
    return argThat(logged -> logged.inputTokens() == input && logged.outputTokens() == output
        && logged.outcome().equals(outcome) && logged.attempts() == attempts);
  }
}
