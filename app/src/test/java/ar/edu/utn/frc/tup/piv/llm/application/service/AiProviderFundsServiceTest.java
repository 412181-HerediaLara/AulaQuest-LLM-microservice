package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EnabledModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeclareFunds;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionAmountException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UnknownConsumptionProviderException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AiProviderFundsServiceTest {

  private static final Instant NOW = Instant.parse("2026-10-10T14:00:00Z");
  private static final UUID ADMIN = UUID.fromString("3f1c0a52-7a4e-4f7e-9b6d-5d0c2a1b9e11");
  private static final UUID KEY = UUID.fromString("9d3b0f7e-1c1a-4d55-8f0e-0b3c7f4a1111");
  private static final CallerIdentity ACTOR =
      new CallerIdentity("backoffice-service", ADMIN, "req-1", null);

  private final AiConsumptionQueryPort queries = mock(AiConsumptionQueryPort.class);
  private final AiProviderFundsPort funds = mock(AiProviderFundsPort.class);
  private final EnabledModelDeploymentPort deployments = mock(EnabledModelDeploymentPort.class);
  private final FundsBookkeeping bookkeeping = mock(FundsBookkeeping.class);
  private AiProviderFundsService service;

  @BeforeEach
  void setUp() {
    when(bookkeeping.newNode()).thenReturn(new ObjectMapper().createObjectNode());
    when(bookkeeping.replay(any(), any(), anyString())).thenReturn(Optional.empty());
    doAnswer(
            call -> {
              call.<Runnable>getArgument(0).run();
              return null;
            })
        .when(bookkeeping)
        .commit(any(), any(), any(), any(), any());
    when(funds.latestByProvider()).thenReturn(Map.of());
    when(deployments.listEnabledDeployments()).thenReturn(List.of());
    service =
        new AiProviderFundsService(
            queries,
            funds,
            deployments,
            new ProviderNames("groq=Groq"),
            bookkeeping,
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static ProviderFundsEntry entry(String provider, String amount) {
    return new ProviderFundsEntry(
        UUID.randomUUID(), provider, new BigDecimal(amount), "recarga", ADMIN, NOW);
  }

  private static DeclareFunds command(String provider, String amount, String reason) {
    return new DeclareFunds(provider, amount, reason, KEY, ACTOR);
  }

  @Test
  void theBalanceIsDeclaredMinusConsumed() {
    when(queries.consumedByProvider(false))
        .thenReturn(List.of(new ProviderUsage("groq", new BigDecimal("3.25000000"))));
    when(funds.latestByProvider()).thenReturn(Map.of("groq", entry("groq", "20.0000")));

    var result = service.providers(false);

    assertThat(result).hasSize(1);
    assertThat(result.get(0).displayName()).isEqualTo("Groq");
    assertThat(result.get(0).fundedUsd()).isEqualByComparingTo("20");
    assertThat(result.get(0).remainingUsd()).isEqualByComparingTo("16.75");
    assertThat(result.get(0).lastUpdate().createdBy()).isEqualTo(ADMIN);
  }

  @Test
  void aProviderNeverFundedHasZeroAndANegativeRemaining() {
    when(queries.consumedByProvider(false))
        .thenReturn(List.of(new ProviderUsage("acme", new BigDecimal("1.50000000"))));

    var result = service.providers(false).get(0);

    assertThat(result.fundedUsd()).isEqualByComparingTo("0");
    assertThat(result.lastUpdate()).isNull();
    assertThat(result.remainingUsd()).isEqualByComparingTo("-1.5");
  }

  @Test
  void aProviderWithoutUsageDoesNotAppear() {
    when(queries.consumedByProvider(false)).thenReturn(List.of());
    when(funds.latestByProvider()).thenReturn(Map.of("groq", entry("groq", "40.0000")));

    assertThat(service.providers(false)).isEmpty();
  }

  @Test
  void theSummaryBalanceAddsUpTheProvidersWithUsage() {
    when(queries.consumedByProvider(true))
        .thenReturn(
            List.of(
                new ProviderUsage("groq", new BigDecimal("15.00000000")),
                new ProviderUsage("openrouter", new BigDecimal("3.25000000"))));
    when(funds.latestByProvider())
        .thenReturn(
            Map.of("groq", entry("groq", "40.0000"), "openrouter", entry("openrouter", "20.0000")));

    var balance = service.balance(true);

    assertThat(balance.fundedUsd()).isEqualByComparingTo("60");
    assertThat(balance.consumedUsd()).isEqualByComparingTo("18.25");
    assertThat(balance.remainingUsd()).isEqualByComparingTo("41.75");
  }

  @Test
  void declaringFundsAppendsTheEntryAndReturnsTheNewBalance() {
    when(queries.consumedByProvider(false))
        .thenReturn(List.of(new ProviderUsage("groq", new BigDecimal("15.00000000"))));
    when(queries.consumedByProvider(true))
        .thenReturn(List.of(new ProviderUsage("groq", new BigDecimal("15.00000000"))));

    var result = service.declareFunds(command(" Groq ", "40", "  recarga de octubre "));

    assertThat(result.providerKey()).isEqualTo("groq");
    assertThat(result.fundedUsd().toPlainString()).isEqualTo("40.0000");
    assertThat(result.remainingUsd()).isEqualByComparingTo("25");
    assertThat(result.lastUpdate().reason()).isEqualTo("recarga de octubre");
    assertThat(result.lastUpdate().createdAt()).isEqualTo(NOW);
    verify(funds).append(result.lastUpdate());
    verify(bookkeeping, never()).release(any(), any());
  }

  @Test
  void aProviderKnownOnlyByItsDeploymentCanBeFunded() {
    when(queries.consumedByProvider(false)).thenReturn(List.of());
    when(queries.consumedByProvider(true)).thenReturn(List.of());
    when(deployments.listEnabledDeployments())
        .thenReturn(List.of(new ModelDeploymentSummary(UUID.randomUUID(), "Groq", "m", "v", "ENABLED")));

    var result = service.declareFunds(command("groq", "5", "alta"));

    assertThat(result.consumedUsd()).isEqualByComparingTo("0");
    assertThat(result.remainingUsd()).isEqualByComparingTo("5");
  }

  @Test
  void anUnknownProviderIsRejectedAndTheKeyIsReleased() {
    when(queries.consumedByProvider(false)).thenReturn(List.of());
    when(queries.consumedByProvider(true)).thenReturn(List.of());

    assertThatThrownBy(() -> service.declareFunds(command("nadie", "5", "x")))
        .isInstanceOf(UnknownConsumptionProviderException.class);

    verify(funds, never()).append(any());
    verify(bookkeeping).release(ACTOR, KEY);
  }

  @Test
  void aFailureWhileSavingReleasesTheKeyAndPropagates() {
    when(queries.consumedByProvider(anyBoolean())).thenReturn(List.of(new ProviderUsage("groq", BigDecimal.ONE)));
    doAnswer(
            call -> {
              throw new IllegalStateException("base caida");
            })
        .when(funds)
        .append(any());

    assertThatThrownBy(() -> service.declareFunds(command("groq", "5", "x")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("base caida");
    verify(bookkeeping).release(ACTOR, KEY);
  }

  @Test
  void anInvalidAmountFailsBeforeTouchingTheIdempotencyKey() {
    assertThatThrownBy(() -> service.declareFunds(command("groq", "1.00001", "x")))
        .isInstanceOf(InvalidConsumptionAmountException.class);
    assertThatThrownBy(() -> service.declareFunds(command("groq", "-1", "x")))
        .isInstanceOf(InvalidConsumptionAmountException.class);

    verify(bookkeeping, never()).replay(any(), any(), anyString());
    verify(bookkeeping, never()).release(any(), any());
  }

  @Test
  void aMissingOrTooLongReasonIsRejected() {
    assertThatThrownBy(() -> service.declareFunds(command("groq", "5", "  ")))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .hasMessageContaining("reason es obligatorio");
    assertThatThrownBy(() -> service.declareFunds(command("groq", "5", null)))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.declareFunds(command("groq", "5", "x".repeat(501))))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .hasMessageContaining("500");
  }

  @Test
  void withoutTheAdminIdentityTheRequestIsForbidden() {
    var anonymous = new CallerIdentity("backoffice-service", null, "req-1", null);

    assertThatThrownBy(() -> service.declareFunds(new DeclareFunds("groq", "5", "x", KEY, anonymous)))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e).value()).isEqualTo(403);
              assertThat(e.code()).isEqualTo("LLM_DELEGATED_IDENTITY_INVALID");
            });
    assertThatThrownBy(() -> service.declareFunds(new DeclareFunds("groq", "5", "x", KEY, null)))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void aProviderKeyThatIsNullIsUnknown() {
    when(queries.consumedByProvider(anyBoolean())).thenReturn(List.of());

    assertThatThrownBy(() -> service.declareFunds(command(null, "5", "x")))
        .isInstanceOf(UnknownConsumptionProviderException.class);
  }

  @Test
  void repeatingTheSameRequestReturnsTheStoredResultWithoutWriting() {
    var stored = new ObjectMapper().createObjectNode();
    stored.put("id", UUID.randomUUID().toString());
    stored.put("provider_key", "groq");
    stored.put("amount_usd", "40.0000");
    stored.put("consumed_usd", "15.00000000");
    stored.put("reason", "recarga");
    stored.put("created_by", ADMIN.toString());
    stored.put("created_at", NOW.toString());
    when(bookkeeping.replay(eq(ACTOR), eq(KEY), anyString())).thenReturn(Optional.of(stored));

    var result = service.declareFunds(command("groq", "40", "recarga"));

    assertThat(result.fundedUsd()).isEqualByComparingTo("40");
    assertThat(result.consumedUsd()).isEqualByComparingTo("15");
    assertThat(result.displayName()).isEqualTo("Groq");
    assertThat(result.lastUpdate().createdAt()).isEqualTo(NOW);
    verify(funds, never()).append(any());
    verify(bookkeeping, never()).commit(any(), any(), any(), any(), any());
  }

  @Test
  void aKeyReusedWithAnotherBodyIsAConflict() {
    when(bookkeeping.replay(any(), any(), anyString()))
        .thenThrow(new IdempotencyConflictException("otro payload", null));

    assertThatThrownBy(() -> service.declareFunds(command("groq", "40", "recarga")))
        .isInstanceOf(IdempotencyConflictException.class);
    verify(funds, never()).append(any());
  }
}
