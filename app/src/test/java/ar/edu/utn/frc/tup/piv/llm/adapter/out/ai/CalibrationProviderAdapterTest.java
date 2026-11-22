package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.LocalSecret;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;

/** The calibration calls the provider with the key where it really lives (ADR-027: the Vault). */
class CalibrationProviderAdapterTest {
  private static final UUID KEY = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();

  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final ProviderCredentialPort credentials = mock(ProviderCredentialPort.class);
  private final CalibrationProviderAdapter adapter =
      new CalibrationProviderAdapter(gateway, mock(ProviderRegistry.class), credentials);

  private static CalibrationCredential copy() {
    return new CalibrationCredential(
        new CalibrationCredential.Identity(KEY, "openai-compatible", "Groq tutor"),
        new CalibrationCredential.Secrets(null, null, "gsk_****"),
        new CalibrationCredential.Status(Map.of(), "ACTIVE", Instant.now()));
  }

  private ProviderCredentialPort.Credential invoked() {
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenReturn(new ProviderReply("{}", 3, 2, "fp"));
    var reply = adapter.invoke(DEPLOYMENT, copy(),
        new CalibrationProviderInvocation("openai/gpt-oss-120b", "prompt", null, Duration.ofSeconds(5)));
    assertThat(reply.inputTokens()).isEqualTo(3);
    var sent = ArgumentCaptor.forClass(ProviderCredentialPort.Credential.class);
    verify(gateway).invoke(eq(DEPLOYMENT), sent.capture(), any());
    return sent.getValue();
  }

  @Test
  void theProviderFinishReasonReachesTheCalibrationReply() {
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenReturn(new ProviderReply("{\"scores\":[", 3, 2, "fp",
        new ProviderReply.ReportedUsage(3, 2), ProviderReply.FinishReason.LENGTH));

    var reply = adapter.invoke(DEPLOYMENT, copy(),
        new CalibrationProviderInvocation("openai/gpt-oss-120b", "prompt", null, Duration.ofSeconds(5)));

    assertThat(reply.finishReason()).isEqualTo("LENGTH");
    assertThat(reply.diagnostic()).startsWith("finish_reason=LENGTH, extracto=\"{\"scores\":[\"");
  }

  @Test
  void theCalibrationCallCarriesTheReasoningEffortOfItsSettings() {
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenReturn(new ProviderReply("{}", 3, 2, "fp"));
    var none = new ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings(
        "v2", null, null, null, null, false, 4096, "none");
    var unset = new ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings(
        "v2", null, null, null, null, false, 4096);

    adapter.invoke(DEPLOYMENT, copy(),
        new CalibrationProviderInvocation("deepseek-v4.1-flash", "prompt", none, Duration.ofSeconds(5)));
    adapter.invoke(DEPLOYMENT, copy(),
        new CalibrationProviderInvocation("deepseek-v4.1-flash", "prompt", unset, Duration.ofSeconds(5)));

    var sent = org.mockito.ArgumentCaptor.forClass(ProviderInvocation.class);
    org.mockito.Mockito.verify(gateway, org.mockito.Mockito.times(2)).invoke(eq(DEPLOYMENT), any(), sent.capture());
    assertThat(sent.getAllValues()).extracting(value -> value.settings().reasoningEffort())
        .containsExactly("none", null);
  }

  @Test
  void aProviderWithoutFinishReasonLeavesItUnknownInsteadOfInventingOne() {
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    var reply = adapter.invoke(DEPLOYMENT, copy(),
        new CalibrationProviderInvocation("openai/gpt-oss-120b", "prompt", null, Duration.ofSeconds(5)));

    assertThat(reply.finishReason()).isEqualTo("UNKNOWN");
  }

  @Test
  void aKeyStoredInTheVaultIsReadFromTheVault() {
    when(credentials.get(KEY)).thenReturn(Optional.of(new ProviderCredentialPort.Credential(
        new ProviderCredentialPort.CredentialIdentity(KEY, "openai-compatible", "Groq tutor"),
        new ProviderCredentialPort.CredentialSecrets(null, null, "gsk_****", "tpi/g03/llm-providers/global/k", 2),
        new ProviderCredentialPort.CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));

    assertThat(invoked().secretHandle()).isEqualTo(new VaultSecret("tpi/g03/llm-providers/global/k", 2));
  }

  @Test
  void withoutTheStoredKeyTheCalibrationCopyIsUsed() {
    when(credentials.get(KEY)).thenReturn(Optional.empty());

    assertThat(invoked().secretHandle()).isInstanceOf(LocalSecret.class);
  }

  private static ProviderException limited() {
    return new ProviderException("PROVIDER_HTTP_429", "rate limited", null, ProviderFailure.http(429));
  }

  @Test
  void existingParserRefinesTheOriginalAttemptWithoutInventingUsageOrAnotherRow() {
    var physical = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort.class);
    var prices = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort.class);
    when(physical.prepare(any())).thenReturn(true);
    when(prices.findSnapshot(any(), any(), any())).thenReturn(Optional.empty());
    var telemetry = mock(ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.EconomicTelemetry.class);
    var observer = new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalAccounting(
        physical, prices, telemetry, true);
    var observed = new CalibrationProviderAdapter(gateway, mock(ProviderRegistry.class), credentials, 0, 0, observer);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenAnswer(invocation -> {
      var session = ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope.currentAttempt();
      session.prepare(new ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target("synthetic", "model", null));
      session.reported(null, null);
      return new ProviderReply("synthetic", 0, 0, null);
    });
    org.slf4j.MDC.put("requestId", "synthetic-request");
    org.slf4j.MDC.put("traceparent", "synthetic-trace");
    try {
      var raw = observed.invoke(DEPLOYMENT, copy(), call());
      assertThat(raw.parsed(() -> 85)).isEqualTo(85);
      var evidence = ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence.class);
      verify(physical, times(3)).record(any(), evidence.capture());
      assertThat(evidence.getValue().outcome()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence.Outcome.VALID);
      assertThat(evidence.getValue().usage().quality())
          .isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage.Quality.UNKNOWN);
      verify(physical).prepare(any());
    } finally {
      org.slf4j.MDC.clear();
    }
  }

  private final List<Long> waits = new ArrayList<>();

  private CalibrationProviderAdapter retrying(int max) {
    when(credentials.get(KEY)).thenReturn(Optional.empty());
    return new CalibrationProviderAdapter(gateway, mock(ProviderRegistry.class), credentials,
        new CalibrationProviderAdapter.Retries(max, Duration.ofSeconds(2)), waits::add);
  }

  private static CalibrationProviderInvocation call() {
    return new CalibrationProviderInvocation("openai/gpt-oss-120b", "prompt", null, Duration.ofSeconds(5));
  }

  @Test
  void observationOffPreservesTheExistingCallWithoutReadingEconomicPersistence() {
    var attempts = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort.class);
    var prices = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort.class);
    var telemetry = mock(ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.EconomicTelemetry.class);
    var observer = new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalAccounting(
        attempts, prices, telemetry, false);
    var uncharged = new CalibrationProviderAdapter(gateway, mock(ProviderRegistry.class), credentials, 0, 0, observer);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenReturn(new ProviderReply("{}", 3, 2, "fp"));
    assertThat(uncharged.invoke(DEPLOYMENT, copy(), call()).inputTokens()).isEqualTo(3);
    org.mockito.Mockito.verifyNoInteractions(attempts, prices, telemetry);
    assertThat(ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope.currentOperation()).isNull();
  }

  @Test
  void aRateLimitedCaseWaitsLongerEachTimeAndThenGoesOn() {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(limited(), limited())
        .thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    assertThat(adapter.invoke(DEPLOYMENT, copy(), call()).inputTokens()).isEqualTo(3);
    assertThat(waits).containsExactly(2_000L, 4_000L);
  }

  // Con los casos y las repeticiones a la vez, cada llamada reintenta por su cuenta: ninguna se pierde.
  @Test
  void concurrentRateLimitedCallsEachRetryOnTheirOwnAndNoneIsLost() throws Exception {
    var concurrentWaits = java.util.Collections.synchronizedList(new ArrayList<Long>());
    when(credentials.get(KEY)).thenReturn(Optional.empty());
    var shared = new CalibrationProviderAdapter(gateway, mock(ProviderRegistry.class), credentials,
        new CalibrationProviderAdapter.Retries(3, Duration.ofSeconds(2)), concurrentWaits::add);
    var attemptsByPrompt = new java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>();
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenAnswer(invocation -> {
      String prompt = invocation.getArgument(2, ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation.class).prompt();
      if (attemptsByPrompt.computeIfAbsent(prompt, key -> new java.util.concurrent.atomic.AtomicInteger())
          .incrementAndGet() == 1) {
        throw limited();
      }
      return new ProviderReply("{}", 3, 2, "fp");
    });

    try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
      var futures = new ArrayList<java.util.concurrent.Future<Integer>>();
      for (int index = 0; index < 10; index++) {
        var invocation = new CalibrationProviderInvocation("openai/gpt-oss-120b", "caso " + index, null,
            Duration.ofSeconds(5));
        futures.add(workers.submit(() -> shared.invoke(DEPLOYMENT, copy(), invocation).inputTokens()));
      }
      for (var future : futures) {
        assertThat(future.get()).isEqualTo(3);
      }
    }

    verify(gateway, times(20)).invoke(eq(DEPLOYMENT), any(), any());
    assertThat(concurrentWaits).hasSize(10).containsOnly(2_000L);
  }

  // Was 15 s, 30 s and 60 s; the short waits now double from 2 s and stop at 10 s.
  @Test
  void afterTheLastRetryTheRateLimitGoesUp_andTheWaitNeverPassesTenSeconds() {
    var adapter = retrying(4);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenThrow(limited());

    assertThatThrownBy(() -> adapter.invoke(DEPLOYMENT, copy(), call())).isInstanceOf(ProviderException.class);
    verify(gateway, times(5)).invoke(eq(DEPLOYMENT), any(), any());
    assertThat(waits).containsExactly(2_000L, 4_000L, 8_000L, 10_000L);
  }

  @Test
  void theWaitNeverPassesTenSeconds() {
    var adapter = retrying(6);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenThrow(limited());

    assertThatThrownBy(() -> adapter.invoke(DEPLOYMENT, copy(), call())).isInstanceOf(ProviderException.class);
    assertThat(waits).containsExactly(2_000L, 4_000L, 8_000L, 10_000L, 10_000L, 10_000L);
    assertThat(waits).allSatisfy(wait -> assertThat(wait).isLessThanOrEqualTo(10_000L));
  }

  @Test
  void aProviderBrieflyOverCapacityIsRetriedLikeARateLimit() {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(new ProviderException("PROVIDER_HTTP_503", "over capacity", null, ProviderFailure.http(503)))
        .thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    assertThat(adapter.invoke(DEPLOYMENT, copy(), call()).inputTokens()).isEqualTo(3);
    assertThat(waits).containsExactly(2_000L);
  }

  // Transient failures other than 429/503: a 500, a 502 and a transport cut (the timeout has its own, longer wait).
  static Stream<ProviderFailure> transientFailures() {
    return Stream.of(
        ProviderFailure.http(500),
        ProviderFailure.http(502),
        ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE));
  }

  private static ProviderException timedOut() {
    return new ProviderException("PROVIDER_FAILURE", "slow", null, ProviderFailure.of(ProviderFailureCategory.TIMEOUT));
  }

  private static CalibrationProviderInvocation callWithDeadline(Instant deadline) {
    return new CalibrationProviderInvocation("openai/gpt-oss-120b", "prompt", null, Duration.ofSeconds(5), deadline);
  }

  @Test
  void aTimeoutWaitsLongerEachTimeThanARateLimit() {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(timedOut(), timedOut(), timedOut())
        .thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    assertThat(adapter.invoke(DEPLOYMENT, copy(), call()).inputTokens()).isEqualTo(3);
    assertThat(waits).containsExactly(5_000L, 15_000L, 45_000L);
  }

  @Test
  void aTimeoutWaitThatFitsTheRunBudgetIsUsed() {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(timedOut())
        .thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    adapter.invoke(DEPLOYMENT, copy(), callWithDeadline(Instant.now().plus(Duration.ofMinutes(5))));
    assertThat(waits).containsExactly(5_000L);
  }

  @Test
  void aTimeoutWaitThatDoesNotFitTheRunBudgetFallsBackToTheUsualWait() {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(timedOut(), timedOut())
        .thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    adapter.invoke(DEPLOYMENT, copy(), callWithDeadline(Instant.now().plus(Duration.ofSeconds(3))));
    assertThat(waits).containsExactly(2_000L, 4_000L);
  }

  @Test
  void aRunWithoutTimeoutsKeepsTheUsualWaits() {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(limited())
        .thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    adapter.invoke(DEPLOYMENT, copy(), callWithDeadline(Instant.now().plus(Duration.ofMinutes(5))));
    assertThat(waits).containsExactly(2_000L);
    waits.clear();
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenReturn(new ProviderReply("{}", 3, 2, "fp"));
    adapter.invoke(DEPLOYMENT, copy(), call());
    assertThat(waits).isEmpty();
  }

  @Test
  void aZeroTimeoutWaitKeepsTheUsualWait() {
    when(credentials.get(KEY)).thenReturn(Optional.empty());
    var zero = new CalibrationProviderAdapter(gateway, mock(ProviderRegistry.class), credentials,
        new CalibrationProviderAdapter.Retries(3, Duration.ofSeconds(2), Duration.ZERO), waits::add);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(timedOut())
        .thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    zero.invoke(DEPLOYMENT, copy(), call());
    assertThat(waits).containsExactly(2_000L);
  }

  @ParameterizedTest
  @MethodSource("transientFailures")
  void aTransientFailureIsRetriedAndTheSecondAnswerGoesOn(ProviderFailure failure) {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(new ProviderException("PROVIDER_FAILURE", "transient", null, failure))
        .thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    assertThat(adapter.invoke(DEPLOYMENT, copy(), call()).inputTokens()).isEqualTo(3);
    assertThat(waits).containsExactly(2_000L);
  }

  // Deterministic rejections: the same request would fail the same way, so they go up at once.
  static Stream<ProviderFailure> deterministicFailures() {
    return Stream.of(
        ProviderFailure.of(ProviderFailureCategory.INVALID_REQUEST),
        ProviderFailure.http(403),
        ProviderFailure.http(413));
  }

  @ParameterizedTest
  @MethodSource("deterministicFailures")
  void aDeterministicFailureGoesUpAtOnce(ProviderFailure failure) {
    var adapter = retrying(3);
    var original = new ProviderException("DETERMINISTIC", "rejected", null, failure);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenThrow(original);

    assertThatThrownBy(() -> adapter.invoke(DEPLOYMENT, copy(), call())).isSameAs(original);
    verify(gateway, times(1)).invoke(eq(DEPLOYMENT), any(), any());
    assertThat(waits).isEmpty();
  }

  @Test
  void anEmptyReplyTwiceThenAValidOneReturnsTheValidOne() {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenReturn(new ProviderReply(null, 0, 0, "fp"), new ProviderReply("   ", 0, 0, "fp"),
            new ProviderReply("{}", 3, 2, "fp"));

    assertThat(adapter.invoke(DEPLOYMENT, copy(), call()).inputTokens()).isEqualTo(3);
    verify(gateway, times(3)).invoke(eq(DEPLOYMENT), any(), any());
    assertThat(waits).containsExactly(2_000L, 4_000L);
  }

  @Test
  void anEmptyReplyAlwaysIsReturnedAsIsAfterTheRetries() {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenReturn(new ProviderReply(" ", 0, 0, "fp"));

    var reply = adapter.invoke(DEPLOYMENT, copy(), call());

    assertThat(reply.text()).isEqualTo(" ");
    verify(gateway, times(4)).invoke(eq(DEPLOYMENT), any(), any());
    assertThat(waits).containsExactly(2_000L, 4_000L, 8_000L);
  }

  @Test
  void aServiceUnavailableThatStaysDownGoesUpAfterTheRetries() {
    var adapter = retrying(2);
    var unavailable = new ProviderException("PROVIDER_HTTP_503", "over capacity", null, ProviderFailure.http(503));
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenThrow(unavailable);

    assertThatThrownBy(() -> adapter.invoke(DEPLOYMENT, copy(), call())).isSameAs(unavailable);
    verify(gateway, times(3)).invoke(eq(DEPLOYMENT), any(), any());
    assertThat(waits).containsExactly(2_000L, 4_000L);
  }

  @Test
  void otherFailuresAreNotRetried() {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(new ProviderException("PROVIDER_HTTP_401", "bad key", null, ProviderFailure.http(401)));

    assertThatThrownBy(() -> adapter.invoke(DEPLOYMENT, copy(), call())).hasMessage("bad key");
    assertThat(waits).isEmpty();
  }

  // Adapted: now asserts that the original failure instance goes up, not just any ProviderException.
  @Test
  void aStoppedRunDoesNotKeepWaiting() {
    when(credentials.get(KEY)).thenReturn(Optional.empty());
    var adapter = new CalibrationProviderAdapter(gateway, mock(ProviderRegistry.class), credentials,
        new CalibrationProviderAdapter.Retries(3, Duration.ofSeconds(2)), millis -> {
          throw new InterruptedException("stop");
        });
    var original = limited();
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenThrow(original);

    assertThatThrownBy(() -> adapter.invoke(DEPLOYMENT, copy(), call())).isSameAs(original);
    verify(gateway, times(1)).invoke(eq(DEPLOYMENT), any(), any());
    assertThat(Thread.interrupted()).isTrue();
  }
}
