package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessResourceFailureException;

/** Fallos de la frontera de admisión; la atomicidad se demuestra en los IT PostgreSQL. */
class GatewayPhysicalAccountingTest {
  private final PhysicalAttemptPort physical = mock(PhysicalAttemptPort.class);
  private final AiModelPricePort prices = mock(AiModelPricePort.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final GatewayPhysicalAccounting observer =
      new GatewayPhysicalAccounting(physical, prices, new EconomicTelemetry(meters), true);
  private final EconomicLedgerPort.Target target = new EconomicLedgerPort.Target("synthetic", "model", UUID.randomUUID());

  @BeforeEach
  void trace() {
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, "synthetic-request");
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, "synthetic-trace");
    when(physical.prepare(any())).thenReturn(true);
    when(prices.findSnapshot(any(), any(), any())).thenReturn(Optional.empty());
  }

  @AfterEach
  void close() {
    MDC.clear();
    meters.close();
  }

  @Test
  void aUserKeyStillQuotesAndAuthorizesBecauseOnlyTheStudentKeyIsOutsideThePlatformMoney() {
    var quotes = mock(ProviderCostQuotes.class);
    var ledger = mock(ProviderCostLedgerPort.class);
    var claim = new ProviderCostLedgerPort.Claim(UUID.randomUUID(), UUID.randomUUID());
    var financial = new ProviderCostSession(ledger, claim, Instant.now().plusSeconds(2));
    var accounting = new GatewayPhysicalAccounting(physical, prices, new EconomicTelemetry(meters), true, null, quotes);
    when(quotes.quote(any(), any(), any())).thenReturn(new ProviderCostQuotes.Quote(BigDecimal.ONE, false));
    when(ledger.authorize(any(), any(), any())).thenReturn(true);
    var own = new EconomicLedgerPort.Target("openai-compatible", "model", UUID.randomUUID(),
        new EconomicLedgerPort.CredentialAttribution(UUID.randomUUID(), "USER"));
    ProviderCostScope.with(financial, () -> GatewayPhysicalScope.operation(() ->
        accounting.execute(ModelFunction.TUTOR, AiCallAttribution.NONE, Duration.ofSeconds(5), session -> {
          session.prepare(own);
          session.finish(PhysicalEvidence.Outcome.VALID);
          return "user";
        })));
    verify(quotes).quote(any(), any(), any());
    verify(ledger).authorize(any(), any(), any());
  }

  @Test
  void aStudentKeyKeepsOnePhysicalFactAndNeverEntersThePlatformCreditQuote() {
    for (String scope : new String[] {"STUDENT"}) {
      var quotes = mock(ProviderCostQuotes.class);
      var ledger = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.class);
      var claim = new ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Claim(
          UUID.randomUUID(), UUID.randomUUID());
      var financial = new ProviderCostSession(ledger, claim, Instant.now().plusSeconds(2));
      var personal = new GatewayPhysicalAccounting(physical, prices, new EconomicTelemetry(meters), true, null, quotes);
      var own = new EconomicLedgerPort.Target("openai-compatible", "model", UUID.randomUUID(),
          new EconomicLedgerPort.CredentialAttribution(UUID.randomUUID(), scope));
      ProviderCostScope.with(financial, () -> GatewayPhysicalScope.operation(() ->
          personal.execute(ModelFunction.TUTOR, AiCallAttribution.NONE, Duration.ofSeconds(5), session -> {
            session.prepare(own);
            session.finish(PhysicalEvidence.Outcome.VALID);
            return scope;
          })));
      verify(quotes, never()).quote(any(), any(), any());
      verify(ledger, never()).authorize(any(), any(), any());
    }
    verify(physical).prepare(any());
  }

  @Test
  void disabledModeNeverReadsPriceOrTouchesPhysicalPersistenceEvenWithoutTrace() {
    MDC.clear();
    var disabled = new GatewayPhysicalAccounting(physical, prices, new EconomicTelemetry(meters), false);
    assertThat(disabled.<String>execute(ModelFunction.TUTOR, AiCallAttribution.NONE, Duration.ofSeconds(5), session -> {
      assertThat(session).isNull();
      return "legacy";
    })).isEqualTo("legacy");
    verifyNoInteractions(physical, prices);
  }

  @Test
  void certifiedLocalEmbeddingKeepsOnePhysicalFactWithoutInventingAPriceOrFinancialRetention() {
    var quotes = mock(ProviderCostQuotes.class);
    var ledger = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.class);
    Instant deadline = Instant.now().plusSeconds(2).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    var claim = new ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Claim(UUID.randomUUID(), UUID.randomUUID());
    var financial = new ProviderCostSession(ledger, claim, deadline);
    var local = new GatewayPhysicalAccounting(physical, prices, new EconomicTelemetry(meters), true, null, quotes);
    when(quotes.nonBillableLocal(target)).thenReturn(true);
    ProviderCostScope.with(financial, () -> GatewayPhysicalScope.operation(() ->
        local.execute(ModelFunction.EMBEDDING, AiCallAttribution.NONE, Duration.ofSeconds(5), session -> {
          session.prepare(target);
          session.embeddings(12, 12);
          session.finish(PhysicalEvidence.Outcome.VALID);
          return "local";
        })));
    var request = ArgumentCaptor.forClass(PhysicalAttemptPort.Request.class);
    verify(physical).prepare(request.capture());
    assertThat(request.getValue().attempt().price()).isNull();
    assertThat(request.getValue().deadline()).isEqualTo(deadline);
    verify(ledger).capacity(claim);
    verify(ledger, never()).authorize(any(), any(), any());
    verify(quotes, never()).quote(any(), any(), any());
    when(ledger.capacity(claim)).thenThrow(new EconomicFailure(EconomicFailure.Reason.STALE_CLAIM));
    assertThatThrownBy(() -> ProviderCostScope.with(financial, () -> GatewayPhysicalScope.operation(() ->
        local.execute(ModelFunction.EMBEDDING, AiCallAttribution.NONE, Duration.ofSeconds(5), session -> {
          session.prepare(target);
          return "must not dispatch";
        })))).isInstanceOf(EconomicFailure.class);
    verify(physical, times(1)).prepare(any());
    assertThat(ProviderCostScope.current()).isNull();
  }

  @Test
  void missingTraceIsTypedConfigurationFailureBeforeDispatch() {
    MDC.clear();
    assertThatThrownBy(() -> GatewayPhysicalScope.operation(() ->
        observer.execute(ModelFunction.TUTOR, AiCallAttribution.NONE, Duration.ofSeconds(5), session -> "unused")))
        .isInstanceOfSatisfying(EconomicFailure.class,
            failure -> assertThat(failure.reason()).isEqualTo(EconomicFailure.Reason.MISSING_CONFIGURATION));
    verifyNoInteractions(physical, prices);
  }

  @Test
  void missingOperationScopeCannotInventAnEconomicIdentity() {
    assertThatThrownBy(() -> observer.session(ModelFunction.TUTOR, AiCallAttribution.NONE, Duration.ofSeconds(5)))
        .isInstanceOfSatisfying(EconomicFailure.class,
            failure -> assertThat(failure.reason()).isEqualTo(EconomicFailure.Reason.MISSING_CONFIGURATION));
    verifyNoInteractions(physical, prices);
  }

  @Test
  void priceLookupFailurePreventsPrepareAndProviderAndKeepsInternalCause() {
    var cause = new DataAccessResourceFailureException("synthetic-db-failure");
    when(prices.findSnapshot(any(), any(), any())).thenThrow(cause);
    var dispatched = new AtomicBoolean();
    assertThatThrownBy(() -> GatewayPhysicalScope.operation(() ->
        observer.execute(ModelFunction.TUTOR, AiCallAttribution.NONE, Duration.ofSeconds(5), session -> {
          session.prepare(target);
          dispatched.set(true);
          return "unused";
        }))).isInstanceOfSatisfying(EconomicFailure.class, failure -> {
          assertThat(failure.reason()).isEqualTo(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE);
          assertThat(failure.getCause()).isSameAs(cause);
        });
    assertThat(dispatched).isFalse();
    verifyNoInteractions(physical);
  }

  @Test
  void replayNeverAuthorizesProviderCallbackOrAnotherObservation() {
    when(physical.prepare(any())).thenReturn(false);
    var dispatched = new AtomicBoolean();
    assertThatThrownBy(() -> GatewayPhysicalScope.operation(() ->
        observer.execute(ModelFunction.TUTOR, AiCallAttribution.NONE, Duration.ofSeconds(5), session -> {
          session.prepare(target);
          dispatched.set(true);
          return "unused";
        }))).isInstanceOfSatisfying(EconomicFailure.class,
            failure -> assertThat(failure.reason()).isEqualTo(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT));
    assertThat(dispatched).isFalse();
    verify(physical, times(1)).prepare(any());
    verify(physical, never()).record(any(), any());
  }

  @Test
  void emptyAndPartialUsageReportsPreserveKnownEvidenceInMemory() {
    GatewayPhysicalScope.operation(() -> observer.execute(ModelFunction.SOCIAL_MODERATION,
        AiCallAttribution.NONE, Duration.ofSeconds(5), session -> {
          session.prepare(target);
          session.reported(7, null);
          session.reported(null, null);
          session.reported(null, 3);
          session.finish(PhysicalEvidence.Outcome.VALID);
          return null;
        }));
    var evidence = ArgumentCaptor.forClass(PhysicalEvidence.class);
    verify(physical, times(4)).record(any(), evidence.capture());
    assertThat(evidence.getAllValues().get(1).usage()).isEqualTo(new TokenUsage(7, null, TokenUsage.Quality.REPORTED));
    assertThat(evidence.getValue().usage()).isEqualTo(new TokenUsage(7, 3, TokenUsage.Quality.REPORTED));
    assertThat(meters.get("llm.gateway.economy.physical.observations").counter().count()).isEqualTo(1);
  }

  @Test
  void modelContextKeepsMissingReportedUsageUnknown() {
    assertThat(missingUsageAfterQuote(true)).isEqualTo(TokenUsage.unknown());
  }

  @Test
  void byteBpeKeepsItsExistingEstimatedUsage() {
    assertThat(missingUsageAfterQuote(false).quality()).isEqualTo(TokenUsage.Quality.ESTIMATED);
  }

  private TokenUsage missingUsageAfterQuote(boolean requiresReportedUsage) {
    var quotes = mock(ProviderCostQuotes.class);
    var ledger = mock(ProviderCostLedgerPort.class);
    var claim = new ProviderCostLedgerPort.Claim(UUID.randomUUID(), UUID.randomUUID());
    var financial = new ProviderCostSession(ledger, claim, Instant.now().plusSeconds(30));
    var local = new GatewayPhysicalAccounting(physical, prices, new EconomicTelemetry(meters), true, null, quotes);
    var price = new PriceSnapshot(BigDecimal.ONE, BigDecimal.ONE, "synthetic", Instant.EPOCH);
    var bounds = new ProviderCostQuotes.DispatchBounds(1, 1, "a".repeat(64));
    when(prices.findSnapshot(any(), any(), any())).thenReturn(Optional.of(price));
    when(quotes.quote(any(), any(), any())).thenReturn(new ProviderCostQuotes.Quote(BigDecimal.ONE, requiresReportedUsage));
    when(ledger.authorize(any(), any(), any())).thenReturn(true);
    var reply = new ProviderReply("ok", 0, 0, null, new ProviderReply.ReportedUsage(null, null));
    ProviderCostScope.with(financial, () -> GatewayPhysicalScope.operation(() ->
        local.execute(ModelFunction.TUTOR, AiCallAttribution.NONE, Duration.ofSeconds(5), session -> {
          session.prepare(target, bounds);
          session.reply(reply, 99);
          session.finish(PhysicalEvidence.Outcome.VALID);
          return null;
        })));
    var evidence = ArgumentCaptor.forClass(PhysicalEvidence.class);
    verify(physical, atLeastOnce()).record(any(), evidence.capture());
    return evidence.getValue().usage();
  }

  @Test
  void finishWithoutAUsageCallbackEmitsOnceButAnUnpreparedSessionEmitsNothing() {
    GatewayPhysicalScope.operation(() -> observer.execute(ModelFunction.TUTOR, AiCallAttribution.NONE,
        Duration.ofSeconds(5), session -> {
          session.finish(PhysicalEvidence.Outcome.UNKNOWN);
          return null;
        }));
    verifyNoInteractions(physical);
    assertThat(meters.find("llm.gateway.economy.physical.observations").counter()).isNull();
    GatewayPhysicalScope.operation(() -> observer.execute(ModelFunction.TUTOR, AiCallAttribution.NONE,
        Duration.ofSeconds(5), session -> {
          session.prepare(target);
          session.finish(PhysicalEvidence.Outcome.VALID);
          session.finish(PhysicalEvidence.Outcome.VALID);
          return null;
        }));
    assertThat(meters.get("llm.gateway.economy.physical.observations").counter().count()).isEqualTo(1);
    verify(physical, times(2)).record(any(), any());
  }

  @Test
  void timeoutEvidenceIsWrittenWithoutTheCancellationInterruptAndTheInterruptIsRestored() {
    // Reproduce el DataAccessResourceFailureException del clasificador: el plazo vencido cancela la
    // tarea e interrumpe el hilo; con el flag activo el driver JDBC corta el socket ("I/O error").
    var interruptedDuringWrite = new AtomicBoolean(true);
    doAnswer(invocation -> {
      interruptedDuringWrite.set(Thread.currentThread().isInterrupted());
      return null;
    }).when(physical).record(any(), any());
    var interruptedAfterWrite = new AtomicBoolean();
    GatewayPhysicalScope.operation(() -> observer.execute(ModelFunction.MODERATOR, AiCallAttribution.NONE,
        Duration.ofSeconds(5), session -> {
          session.prepare(target);
          Thread.currentThread().interrupt();
          session.failure(PhysicalEvidence.Outcome.TIMEOUT);
          interruptedAfterWrite.set(Thread.interrupted());
          return null;
        }));
    assertThat(interruptedDuringWrite).isFalse();
    assertThat(interruptedAfterWrite).isTrue();
    var evidence = ArgumentCaptor.forClass(PhysicalEvidence.class);
    verify(physical).record(any(), evidence.capture());
    assertThat(evidence.getValue().outcome()).isEqualTo(PhysicalEvidence.Outcome.TIMEOUT);
    assertThat(meters.find("llm.gateway.economy.persistence").tag("result", "FAILED").counter()).isNull();
  }

  @Test
  void successfulEvidenceOfAnInterruptedThreadIsAlsoWrittenAndTheInterruptIsRestored() {
    // Un apagado que interrumpe tras la respuesta no debe perder el usage: sin él la operación queda EXPOSED.
    var interruptedDuringWrite = new AtomicBoolean(true);
    doAnswer(invocation -> {
      interruptedDuringWrite.set(Thread.currentThread().isInterrupted());
      return null;
    }).when(physical).record(any(), any());
    var interruptedAfterWrite = new AtomicBoolean();
    GatewayPhysicalScope.operation(() -> observer.execute(ModelFunction.MODERATOR, AiCallAttribution.NONE,
        Duration.ofSeconds(5), session -> {
          session.prepare(target);
          Thread.currentThread().interrupt();
          session.finish(PhysicalEvidence.Outcome.VALID);
          interruptedAfterWrite.set(Thread.interrupted());
          return null;
        }));
    assertThat(interruptedDuringWrite).isFalse();
    assertThat(interruptedAfterWrite).isTrue();
    var evidence = ArgumentCaptor.forClass(PhysicalEvidence.class);
    verify(physical).record(any(), evidence.capture());
    assertThat(evidence.getValue().outcome()).isEqualTo(PhysicalEvidence.Outcome.VALID);
  }

  @Test
  void anInterruptedThreadNeverAuthorizesADispatchThatWasAlreadyCancelled() {
    var interruptedDuringPrepare = new AtomicBoolean();
    when(physical.prepare(any())).thenAnswer(invocation -> {
      interruptedDuringPrepare.set(Thread.currentThread().isInterrupted());
      return true;
    });
    GatewayPhysicalScope.operation(() -> observer.execute(ModelFunction.MODERATOR, AiCallAttribution.NONE,
        Duration.ofSeconds(5), session -> {
          Thread.currentThread().interrupt();
          session.prepare(target);
          Thread.interrupted();
          return null;
        }));
    assertThat(interruptedDuringPrepare).isTrue();
  }

  @Test
  void callerCompletionDoesNotCountTheSamePhysicalCostTwice() {
    when(prices.findSnapshot(any(), any(), any())).thenReturn(Optional.of(
        new PriceSnapshot(BigDecimal.ONE, BigDecimal.ONE, "synthetic", Instant.EPOCH)));
    GatewayPhysicalScope.operation(() -> observer.execute(ModelFunction.TUTOR, AiCallAttribution.NONE,
        Duration.ofSeconds(5), session -> {
          session.prepare(target);
          session.reply(new ProviderReply("ok", 2, 3, null), 99);
          session.finish(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence.Outcome.VALID);
          session.failure(ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence.Outcome.TIMEOUT);
          session.reply(new ProviderReply("ok", 2, 3, null), 99);
          return null;
        }));
    assertThat(meters.get("llm.gateway.economy.physical.calculated.usd").counter().count()).isEqualTo(0.005);
    assertThat(meters.get("llm.gateway.economy.physical.observations").counter().count()).isEqualTo(1);
    verify(physical, times(1)).prepare(any());
  }
}
