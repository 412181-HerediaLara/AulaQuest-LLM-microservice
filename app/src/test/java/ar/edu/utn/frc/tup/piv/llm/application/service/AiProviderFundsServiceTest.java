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
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeclareFunds;
import ar.edu.utn.frc.tup.piv.llm.application.model.FundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.KeyFunds;
import ar.edu.utn.frc.tup.piv.llm.application.model.KeyFundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort.PeriodSpend;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort.FundedKey;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EnabledModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.CredentialBalance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionAmountException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UnknownConsumptionProviderException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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
  private final AiCredentialFundsService credentialFunds = mock(AiCredentialFundsService.class);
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
    when(deployments.listEnabledDeployments()).thenReturn(List.of());
    service =
        new AiProviderFundsService(
            queries,
            funds,
            deployments,
            new ProviderNames("groq=Groq"),
            bookkeeping,
            Clock.fixed(NOW, ZoneOffset.UTC),
            credentialFunds);
    when(credentialFunds.credentials(anyBoolean())).thenReturn(List.of());
    when(queries.consumedWithoutCredential(anyBoolean())).thenReturn(Map.of());
  }

  private static CredentialBalance key(String provider, String name, String funded, String consumed) {
    var fundedKey = new FundedKey(UUID.randomUUID(), provider, name, FundedKey.GLOBAL, null, null);
    var ledger = funded == null ? KeyFunds.NONE
        : KeyFunds.of(List.of(new KeyFundsMovement(FundsMovement.SET, entry(provider, funded))));
    return new CredentialBalance(fundedKey, ledger, new BigDecimal(consumed));
  }

  private static ProviderFundsEntry entry(String provider, String amount) {
    return new ProviderFundsEntry(
        UUID.randomUUID(), provider, new BigDecimal(amount), "recarga", ADMIN, NOW);
  }

  private static DeclareFunds command(String provider, String amount, String reason) {
    return new DeclareFunds(provider, amount, reason, KEY, ACTOR);
  }

  @Test
  void aProviderAddsUpItsKeysAndKeepsWhatWasSpentWithoutAKeyApart() {
    when(credentialFunds.credentials(false)).thenReturn(List.of(
        key("openai-compatible", "Groq producción", "20.0000", "3.25"),
        key("openai-compatible", "OpenRouter", "5.0000", "1.00")));
    when(queries.consumedWithoutCredential(false)).thenReturn(Map.of("openai-compatible", new BigDecimal("0.5")));

    var result = service.providers(false);

    assertThat(result).singleElement().satisfies(provider -> {
      assertThat(provider.fundedUsd()).isEqualByComparingTo("25");
      assertThat(provider.consumedUsd()).isEqualByComparingTo("4.25");
      assertThat(provider.remainingUsd()).isEqualByComparingTo("20.75");
      assertThat(provider.keys().count()).isEqualTo(2);
      assertThat(provider.keys().withoutKeyUsd()).isEqualByComparingTo("0.5");
      assertThat(provider.lastUpdate().createdBy()).isEqualTo(ADMIN);
    });
  }

  @Test
  void inThePeriodAProviderAddsUpWhatItsKeysSpentAndKeepsWhatItSpentWithoutAKeyApart() {
    var october = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-10"), false);
    var production = key("openai-compatible", "Groq producción", "20.0000", "3.25");
    var router = key("openai-compatible", "OpenRouter", "5.0000", "1.00");
    var acme = key("acme", "Acme", null, "0");
    when(credentialFunds.credentials(false)).thenReturn(List.of(production, router, acme));
    when(queries.consumedWithoutCredential(false)).thenReturn(Map.of("openai-compatible", new BigDecimal("0.5")));
    when(queries.spentInPeriod(eq(october), any())).thenReturn(new PeriodSpend(
        Map.of(production.credentialId(), new BigDecimal("1.20"), router.credentialId(), new BigDecimal("0.30")),
        Map.of("openai-compatible", new BigDecimal("0.05"))));

    var result = service.providersInPeriod(october);

    assertThat(result).extracting(spend -> spend.balance().providerKey())
        .containsExactly("acme", "openai-compatible");
    assertThat(result.get(0).periodSpentUsd()).isEqualByComparingTo("0");
    assertThat(result.get(0).periodWithoutKeyUsd()).isEqualByComparingTo("0");
    assertThat(result.get(1).periodSpentUsd()).isEqualByComparingTo("1.50");
    assertThat(result.get(1).periodWithoutKeyUsd()).isEqualByComparingTo("0.05");
    assertThat(result.get(1).balance().consumedUsd()).isEqualByComparingTo("4.25");
    verify(credentialFunds).credentials(false);
  }

  @Test
  void aProviderWhoseKeysWereNeverFundedHasZeroAndANegativeRemaining() {
    when(credentialFunds.credentials(false)).thenReturn(List.of(key("acme", "Acme", null, "1.50")));

    var result = service.providers(false).get(0);

    assertThat(result.fundedUsd()).isEqualByComparingTo("0");
    assertThat(result.lastUpdate()).isNull();
    assertThat(result.remainingUsd()).isEqualByComparingTo("-1.5");
  }

  @Test
  void aProviderWithoutKeysHasNoBalanceButShowsWhatItSpent() {
    when(queries.consumedWithoutCredential(false)).thenReturn(Map.of("groq-moderation", new BigDecimal("0.0074")));

    var result = service.providers(false);

    assertThat(result).singleElement().satisfies(provider -> {
      assertThat(provider.fundedUsd()).isEqualByComparingTo("0");
      assertThat(provider.keys().count()).isZero();
      assertThat(provider.keys().withoutKeyUsd()).isEqualByComparingTo("0.0074");
    });
  }

  @Test
  void aProviderWithoutKeysOrUsageDoesNotAppearEvenWithOldProviderFunds() {
    when(queries.consumedWithoutCredential(false)).thenReturn(Map.of("groq", BigDecimal.ZERO));

    assertThat(service.providers(false)).isEmpty();
  }

  @Test
  void theSummaryBalanceAddsUpTheKeysOfEveryProvider() {
    when(credentialFunds.credentials(true)).thenReturn(List.of(
        key("groq", "Groq", "40.0000", "15"), key("openrouter", "OpenRouter", "20.0000", "3.25")));

    var balance = service.balance(true);

    assertThat(balance.fundedUsd()).isEqualByComparingTo("60");
    assertThat(balance.consumedUsd()).isEqualByComparingTo("18.25");
    assertThat(balance.remainingUsd()).isEqualByComparingTo("41.75");
    assertThat(balance.undeclaredProviders()).isZero();
  }

  @Test
  void aProviderThatDeclaredZeroCountsAsDeclared() {
    when(credentialFunds.credentials(true)).thenReturn(List.of(key("groq", "Groq", "0", "1")));

    assertThat(service.balance(true).undeclaredProviders()).isZero();
  }

  @Test
  void everyProviderWithoutAnyDeclarationIsUndeclared() {
    when(credentialFunds.credentials(true)).thenReturn(List.of(
        key("groq", "Groq", null, "1"), key("openrouter", "OpenRouter", null, "2")));

    assertThat(service.balance(true).undeclaredProviders()).isEqualTo(2);
  }

  @Test
  void onlyTheProviderWithoutDeclarationIsCountedInAMixedBalance() {
    when(credentialFunds.credentials(true)).thenReturn(List.of(
        key("groq", "Groq", "40.0000", "15"), key("openrouter", "OpenRouter", null, "3")));

    assertThat(service.balance(true).undeclaredProviders()).isEqualTo(1);
  }

  @Test
  void aProviderWithoutKeysThatOnlySpentWithoutKeyIsUndeclaredButOneWithoutUsageIsNot() {
    when(queries.consumedWithoutCredential(true)).thenReturn(Map.of(
        "groq-moderation", new BigDecimal("0.0074"), "idle", BigDecimal.ZERO));

    assertThat(service.balance(true).undeclaredProviders()).isEqualTo(1);
  }

  @Test
  void aProviderWithKeysButNoUsageIsNotCounted() {
    when(credentialFunds.credentials(true)).thenReturn(List.of(key("fake", "Fake", null, "0")));

    assertThat(service.balance(true).undeclaredProviders()).isZero();
  }

  @Test
  void theNonAiProviderIsLeftOutWhenNonAiIsNotIncluded() {
    when(credentialFunds.credentials(true)).thenReturn(List.of(
        key("groq", "Groq", "40.0000", "15"), key("openrouter", "OpenRouter", null, "3")));
    when(credentialFunds.credentials(false)).thenReturn(List.of(key("groq", "Groq", "40.0000", "15")));

    assertThat(service.balance(false).undeclaredProviders()).isZero();
    assertThat(service.balance(true).undeclaredProviders()).isEqualTo(1);
  }

  @Test
  void declaringProviderFundsStillAppendsTheEntryButTheBalanceComesFromTheKeys() {
    when(queries.consumedByProvider(true))
        .thenReturn(List.of(new ProviderUsage("groq", new BigDecimal("15.00000000"))));
    when(credentialFunds.credentials(false)).thenReturn(List.of(key("groq", "Groq", "10.0000", "4")));

    var result = service.declareFunds(command(" Groq ", "40", "  recarga de octubre "));

    var appended = ArgumentCaptor.forClass(ProviderFundsEntry.class);
    verify(funds).append(appended.capture());
    assertThat(appended.getValue().providerKey()).isEqualTo("groq");
    assertThat(appended.getValue().amountUsd().toPlainString()).isEqualTo("40.0000");
    assertThat(appended.getValue().reason()).isEqualTo("recarga de octubre");
    assertThat(result.providerKey()).isEqualTo("groq");
    assertThat(result.fundedUsd()).isEqualByComparingTo("10");
    assertThat(result.remainingUsd()).isEqualByComparingTo("6");
    verify(bookkeeping, never()).release(any(), any());
  }

  @Test
  void aProviderKnownOnlyByItsDeploymentCanBeFunded() {
    when(queries.consumedByProvider(true)).thenReturn(List.of());
    when(deployments.listEnabledDeployments())
        .thenReturn(List.of(new ModelDeploymentSummary(UUID.randomUUID(), "Groq", "m", "v", "ENABLED")));

    var result = service.declareFunds(command("groq", "5", "alta"));

    assertThat(result.displayName()).isEqualTo("Groq");
    assertThat(result.consumedUsd()).isEqualByComparingTo("0");
    assertThat(result.remainingUsd()).isEqualByComparingTo("0");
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
  void repeatingTheSameRequestReturnsTheCurrentBalanceWithoutWriting() {
    var stored = new ObjectMapper().createObjectNode().put("provider_key", "groq");
    when(bookkeeping.replay(eq(ACTOR), eq(KEY), anyString())).thenReturn(Optional.of(stored));
    when(credentialFunds.credentials(false)).thenReturn(List.of(key("groq", "Groq", "40.0000", "15")));

    var result = service.declareFunds(command("groq", "40", "recarga"));

    assertThat(result.fundedUsd()).isEqualByComparingTo("40");
    assertThat(result.consumedUsd()).isEqualByComparingTo("15");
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
