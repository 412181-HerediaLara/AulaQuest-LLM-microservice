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
import org.junit.jupiter.api.Test;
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
        new CalibrationProviderAdapter.Retries(max, Duration.ofSeconds(15)), waits::add);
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
    assertThat(waits).containsExactly(15_000L, 30_000L);
  }

  @Test
  void afterTheLastRetryTheRateLimitGoesUp_andTheWaitNeverPassesAMinute() {
    var adapter = retrying(4);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenThrow(limited());

    assertThatThrownBy(() -> adapter.invoke(DEPLOYMENT, copy(), call())).isInstanceOf(ProviderException.class);
    verify(gateway, times(5)).invoke(eq(DEPLOYMENT), any(), any());
    assertThat(waits).containsExactly(15_000L, 30_000L, 60_000L, 60_000L);
  }

  @Test
  void aProviderBrieflyOverCapacityIsRetriedLikeARateLimit() {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(new ProviderException("PROVIDER_HTTP_503", "over capacity", null, ProviderFailure.http(503)))
        .thenReturn(new ProviderReply("{}", 3, 2, "fp"));

    assertThat(adapter.invoke(DEPLOYMENT, copy(), call()).inputTokens()).isEqualTo(3);
    assertThat(waits).containsExactly(15_000L);
  }

  @Test
  void otherFailuresAreNotRetried() {
    var adapter = retrying(3);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any()))
        .thenThrow(new ProviderException("PROVIDER_HTTP_401", "bad key", null, ProviderFailure.http(401)));

    assertThatThrownBy(() -> adapter.invoke(DEPLOYMENT, copy(), call())).hasMessage("bad key");
    assertThat(waits).isEmpty();
  }

  @Test
  void aStoppedRunDoesNotKeepWaiting() {
    when(credentials.get(KEY)).thenReturn(Optional.empty());
    var adapter = new CalibrationProviderAdapter(gateway, mock(ProviderRegistry.class), credentials,
        new CalibrationProviderAdapter.Retries(3, Duration.ofSeconds(15)), millis -> {
          throw new InterruptedException("stop");
        });
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenThrow(limited());

    assertThatThrownBy(() -> adapter.invoke(DEPLOYMENT, copy(), call())).isInstanceOf(ProviderException.class);
    assertThat(Thread.interrupted()).isTrue();
  }
}
