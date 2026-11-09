package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.KeyFundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort.PeriodSpend;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort.FundedKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.CredentialBalance;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.FundsChange;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.KeyAccess;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import com.fasterxml.jackson.databind.JsonNode;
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

/** Saldo aproximado por key (2026-10-23): globales, de curso y personales. */
class AiCredentialFundsServiceTest {
  private static final Instant NOW = Instant.parse("2026-10-23T12:00:00Z");
  private static final UUID ADMIN = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final FundedKey GROQ_A = key(FundedKey.GLOBAL, "Groq A", null, null);
  private static final FundedKey GROQ_B = key(FundedKey.GLOBAL, "Groq B", null, null);
  private static final FundedKey COURSE_KEY = key(FundedKey.COURSE, "Key del curso", COURSE, null);
  private static final FundedKey PERSONAL = key(FundedKey.USER, "OpenAI franco", null, TEACHER);

  private final AiProviderFundsPort funds = mock(AiProviderFundsPort.class);
  private final AiConsumptionQueryPort queries = mock(AiConsumptionQueryPort.class);
  private final FundsBookkeeping bookkeeping = mock(FundsBookkeeping.class);
  private final AiCredentialFundsService service =
      new AiCredentialFundsService(funds, queries, bookkeeping, Clock.fixed(NOW, ZoneOffset.UTC),
          new ProviderNames("openai-compatible=OpenAI,groq=Groq"));
  private final CallerIdentity actor = CallerIdentity.ofUser(ADMIN, "req", null);

  @Test
  void aTeacherSeesOnlyTheirOwnKeysWithWhatEachOneSpentInThePeriod() {
    var filter = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-23"), false);
    when(queries.spentInPeriod(eq(filter), anyList()))
        .thenReturn(new PeriodSpend(Map.of(PERSONAL.id(), new BigDecimal("0.40")), Map.of()));

    var mine = service.ownerCredentialsInPeriod(TEACHER, filter);

    assertThat(mine).singleElement().satisfies(item -> {
      assertThat(item.balance().credentialId()).isEqualTo(PERSONAL.id());
      assertThat(item.periodSpentUsd()).isEqualByComparingTo("0.40");
    });
    var ids = ArgumentCaptor.forClass(java.util.Collection.class);
    verify(queries).spentInPeriod(eq(filter), ids.capture());
    assertThat(ids.getValue()).containsExactly(PERSONAL.id());
  }

  @Test
  void anotherTeacherOrOneWithoutKeysSeesNothingAndNoSpendIsRead() {
    var filter = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-23"), false);

    assertThat(service.ownerCredentialsInPeriod(UUID.randomUUID(), filter)).isEmpty();
    verify(queries, never()).spentInPeriod(any(), any());
  }

  private static FundedKey key(String scope, String name, UUID course, UUID owner) {
    return new FundedKey(UUID.randomUUID(), "openai-compatible", name, scope, course, owner);
  }

  private static KeyFundsMovement movement(FundsMovement kind, String amount, Instant at) {
    return new KeyFundsMovement(kind,
        new ProviderFundsEntry(UUID.randomUUID(), "openai-compatible", new BigDecimal(amount), "carga", ADMIN, at));
  }

  private static FundsChange change(String amount) {
    return new FundsChange(amount, " recarga de octubre ", UUID.randomUUID());
  }

  @BeforeEach
  void setUp() {
    when(funds.keys()).thenReturn(List.of(GROQ_A, GROQ_B, COURSE_KEY, PERSONAL));
    when(funds.movementsByCredential(anyList())).thenReturn(Map.of());
    when(queries.consumedByCredentialSince(anyList(), anyMap(), anyBoolean())).thenReturn(Map.of());
    when(bookkeeping.replay(any(), any(), anyString())).thenReturn(Optional.empty());
    when(bookkeeping.newNode()).thenAnswer(call -> new ObjectMapper().createObjectNode());
    when(bookkeeping.commitKeyMovement(any(), any(), any(), any(), any(), any()))
        .thenAnswer(call -> stored(call.getArgument(3), call.getArgument(4)));
  }

  /** Respuesta idempotente de un movimiento, como la arma el servicio. */
  private static JsonNode stored(KeyFundsMovement saved, UUID credentialId) {
    return new ObjectMapper().createObjectNode()
        .put("credential_id", credentialId.toString())
        .put("provider_key", saved.entry().providerKey())
        .put("display_name", "key")
        .put("scope", FundedKey.GLOBAL)
        .put("funded_usd", saved.entry().amountUsd().toPlainString())
        .put("consumed_usd", "0.0000")
        .put("id", saved.entry().id().toString())
        .put("amount_usd", saved.entry().amountUsd().toPlainString())
        .put("reason", saved.entry().reason())
        .put("created_by", saved.entry().createdBy().toString())
        .put("created_at", saved.entry().createdAt().toString())
        .put("movement", saved.movement().name());
  }

  @Test
  void twoAccountsOfTheSameProviderHaveTheirOwnBalanceCountedFromTheirLastCorrection() {
    Instant corrected = NOW.minusSeconds(3600);
    when(funds.movementsByCredential(anyList())).thenReturn(Map.of(GROQ_A.id(), List.of(
        movement(FundsMovement.SET, "10.0000", corrected.minusSeconds(60)),
        movement(FundsMovement.SET, "8.0000", corrected),
        movement(FundsMovement.TOP_UP, "2.0000", NOW))));
    when(queries.consumedByCredentialSince(List.of(GROQ_A.id(), GROQ_B.id(), COURSE_KEY.id()),
        Map.of(GROQ_A.id(), corrected), false))
        .thenReturn(Map.of(GROQ_A.id(), new BigDecimal("2.5"), GROQ_B.id(), new BigDecimal("1")));

    var balances = service.credentials(false);

    assertThat(balances).extracting(CredentialBalance::displayName)
        .containsExactly("Groq A", "Groq B", "Key del curso");
    assertThat(balances.get(0).fundedUsd()).isEqualByComparingTo("10");
    assertThat(balances.get(0).remainingUsd()).isEqualByComparingTo("7.5");
    assertThat(balances.get(0).funds().since()).isEqualTo(corrected);
    assertThat(balances.get(0).funds().lastMovement().movement()).isEqualTo(FundsMovement.TOP_UP);
    assertThat(balances.get(1).fundedUsd()).isEqualByComparingTo("0");
    assertThat(balances.get(1).remainingUsd()).isEqualByComparingTo("-1");
    assertThat(balances.get(1).lastUpdate()).isNull();
  }

  @Test
  void eachScreenSeesOnlyItsKeys() {
    assertThat(service.balances(KeyAccess.course(COURSE), false)).extracting(CredentialBalance::credentialId)
        .containsExactly(COURSE_KEY.id());
    assertThat(service.balances(KeyAccess.course(UUID.randomUUID()), false)).isEmpty();
    assertThat(service.balances(KeyAccess.owner(TEACHER), false)).extracting(CredentialBalance::credentialId)
        .containsExactly(PERSONAL.id());
    assertThat(service.balances(KeyAccess.owner(UUID.randomUUID()), false)).isEmpty();
  }

  @Test
  void correctingAppendsASetThroughTheBookkeeping() {
    var request = change("25.5");

    var result = service.correct(KeyAccess.admin(), GROQ_A.id(), request, actor);

    assertThat(result.credentialId()).isEqualTo(GROQ_A.id());
    var write = ArgumentCaptor.forClass(Runnable.class);
    var saved = ArgumentCaptor.forClass(KeyFundsMovement.class);
    verify(bookkeeping).commitKeyMovement(write.capture(), eq(actor), eq(request.idempotencyKey()),
        saved.capture(), eq(GROQ_A.id()), any());
    write.getValue().run();
    verify(funds).appendMovement(saved.getValue().entry(), GROQ_A.id(), FundsMovement.SET);
    assertThat(saved.getValue().entry().amountUsd()).isEqualByComparingTo("25.5");
    assertThat(saved.getValue().entry().reason()).isEqualTo("recarga de octubre");
    assertThat(saved.getValue().entry().createdAt()).isEqualTo(NOW);
  }

  @Test
  void aTeacherTopsUpTheirOwnKeyButNotSomebodyElses() {
    var owner = CallerIdentity.ofUser(TEACHER, "req", null);

    service.topUp(KeyAccess.owner(TEACHER), PERSONAL.id(), change("5"), owner);

    var saved = ArgumentCaptor.forClass(KeyFundsMovement.class);
    verify(bookkeeping).commitKeyMovement(any(), eq(owner), any(), saved.capture(), eq(PERSONAL.id()), any());
    assertThat(saved.getValue().movement()).isEqualTo(FundsMovement.TOP_UP);
    assertThatThrownBy(() -> service.topUp(KeyAccess.owner(UUID.randomUUID()), PERSONAL.id(), change("5"), owner))
        .isInstanceOf(ResourceNotFoundException.class);
    assertThatThrownBy(() -> service.topUp(KeyAccess.admin(), PERSONAL.id(), change("5"), actor))
        .isInstanceOf(ResourceNotFoundException.class);
  }

  @Test
  void aTopUpOfZeroIsRejectedButACorrectionToZeroIsNot() {
    assertThatThrownBy(() -> service.topUp(KeyAccess.admin(), GROQ_A.id(), change("0"), actor))
        .isInstanceOf(InvalidConsumptionParameterException.class).hasMessageContaining("mayor que cero");

    service.correct(KeyAccess.admin(), GROQ_A.id(), change("0"), actor);
    verify(bookkeeping).commitKeyMovement(any(), any(), any(), any(), eq(GROQ_A.id()), any());
  }

  @Test
  void aRepeatedRequestReturnsTheStoredAnswerWithoutWriting() {
    var saved = movement(FundsMovement.SET, "5.0000", NOW);
    when(bookkeeping.replay(any(), any(), anyString())).thenReturn(Optional.of(stored(saved, GROQ_A.id())));

    var result = service.correct(KeyAccess.admin(), GROQ_A.id(), change("5"), actor);

    assertThat(result.credentialId()).isEqualTo(GROQ_A.id());
    assertThat(result.fundedUsd()).isEqualByComparingTo("5");
    assertThat(result.lastUpdate().createdAt()).isEqualTo(NOW);
    verify(bookkeeping, never()).commitKeyMovement(any(), any(), any(), any(), any(), any());
  }

  @Test
  void anUnknownKeyIsA404WithoutReservingTheIdempotencyKey() {
    assertThatThrownBy(() -> service.correct(KeyAccess.admin(), UUID.randomUUID(), change("5"), actor))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(bookkeeping, never()).replay(any(), any(), anyString());
  }

  @Test
  void aFailureWhileSavingReleasesTheIdempotencyKey() {
    var request = change("5");
    org.mockito.Mockito.doThrow(new IllegalStateException("base caida")).when(bookkeeping)
        .commitKeyMovement(any(), any(), any(), any(), any(), any());

    assertThatThrownBy(() -> service.correct(KeyAccess.admin(), GROQ_A.id(), request, actor))
        .isInstanceOf(IllegalStateException.class);
    verify(bookkeeping).release(actor, request.idempotencyKey());
  }

  @Test
  void theReasonAndTheActorAreRequired() {
    var blank = new FundsChange("5", " ", UUID.randomUUID());
    var tooLong = new FundsChange("5", "x".repeat(501), UUID.randomUUID());
    assertThatThrownBy(() -> service.correct(KeyAccess.admin(), GROQ_A.id(), blank, actor))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.correct(KeyAccess.admin(), GROQ_A.id(), tooLong, actor))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.correct(KeyAccess.admin(), GROQ_A.id(), change("5"), null))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }

  @Test
  void anEmptyScreenDoesNotQueryTheConsumption() {
    when(funds.keys()).thenReturn(List.of());

    assertThat(service.credentials(false)).isEmpty();
    verify(queries, never()).consumedByCredentialSince(anyList(), anyMap(), anyBoolean());
  }

  @Test
  void eachKeyCarriesWhatItSpentInThePeriodApartFromItsBalance() {
    var october = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-23"), false);
    when(queries.consumedByCredentialSince(anyList(), anyMap(), anyBoolean()))
        .thenReturn(Map.of(GROQ_A.id(), new BigDecimal("9")));
    when(queries.spentInPeriod(eq(october), anyList())).thenReturn(new PeriodSpend(
        Map.of(GROQ_A.id(), new BigDecimal("1.25"), PERSONAL.id(), new BigDecimal("4")),
        Map.of("openai-compatible", new BigDecimal("0.5"))));

    var keys = service.credentialsInPeriod(october);

    assertThat(keys).extracting(spend -> spend.balance().displayName())
        .containsExactly("Groq A", "Groq B", "Key del curso");
    assertThat(keys.get(0).periodSpentUsd()).isEqualByComparingTo("1.25");
    assertThat(keys.get(0).balance().consumedUsd()).isEqualByComparingTo("9");
    assertThat(keys.get(1).periodSpentUsd()).isEqualByComparingTo("0");
    assertThat(keys.get(2).periodSpentUsd()).isEqualByComparingTo("0");
  }

  @Test
  void aNegativePageIsRejected() {
    var filter = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-23"), false);

    assertThatThrownBy(() -> service.credentialsInPeriod(filter, -1, 10, "", "key-asc"))
        .isInstanceOf(InvalidConsumptionParameterException.class).hasMessageContaining("page");
  }

  @Test
  void aPageSizeOutOfRangeIsRejected() {
    var filter = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-23"), false);

    assertThatThrownBy(() -> service.credentialsInPeriod(filter, 0, 0, "", "key-asc"))
        .isInstanceOf(InvalidConsumptionParameterException.class).hasMessageContaining("size");
    assertThatThrownBy(() -> service.credentialsInPeriod(filter, 0, 101, "", "key-asc"))
        .isInstanceOf(InvalidConsumptionParameterException.class).hasMessageContaining("size");
  }

  @Test
  void aQueryTooLongIsRejected() {
    var filter = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-23"), false);

    assertThatThrownBy(() -> service.credentialsInPeriod(filter, 0, 10, "x".repeat(201), "key-asc"))
        .isInstanceOf(InvalidConsumptionParameterException.class).hasMessageContaining("q");
  }

  @Test
  void anUnknownSortIsRejected() {
    var filter = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-23"), false);

    assertThatThrownBy(() -> service.credentialsInPeriod(filter, 0, 10, "", "secret-asc"))
        .isInstanceOf(InvalidConsumptionParameterException.class).hasMessageContaining("sort");
  }

  @Test
  void pagedCredentialsReturnTheRequestedPageSizeAndTotal() {
    var filter = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-23"), false);
    when(funds.keys(anyString(), anyList())).thenReturn(List.of(GROQ_A, GROQ_B, COURSE_KEY));
    when(queries.spentInPeriod(eq(filter), anyList()))
        .thenReturn(new PeriodSpend(Map.of(GROQ_A.id(), new BigDecimal("1.25")), Map.of()));

    var page = service.credentialsInPeriod(filter, 0, 2, "", "key-asc");

    assertThat(page.number()).isEqualTo(0);
    assertThat(page.size()).isEqualTo(2);
    assertThat(page.totalItems()).isEqualTo(3);
    assertThat(page.items()).hasSize(2);
    assertThat(page.items()).extracting(s -> s.balance().displayName()).containsExactly("Groq A", "Groq B");
  }

  @Test
  void pagedCredentialsClampToTheLastPageWhenTheRequestedPageExceedsTheTotal() {
    var filter = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-23"), false);
    when(funds.keys(anyString(), anyList())).thenReturn(List.of(GROQ_A));
    when(queries.spentInPeriod(eq(filter), anyList()))
        .thenReturn(new PeriodSpend(Map.of(), Map.of()));

    var page = service.credentialsInPeriod(filter, 5, 1, "", "key-asc");

    // Solo hay un ítem y size 1, por tanto la única página válida es la 0.
    assertThat(page.number()).isEqualTo(0);
    assertThat(page.items()).hasSize(1);
    assertThat(page.totalItems()).isEqualTo(1);
  }

  @Test
  void searchByQueryFiltersKeysByDisplayNameCaseInsensitive() {
    var filter = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-23"), false);
    when(funds.keys("GROQ", List.of("groq"))).thenReturn(List.of(GROQ_A, GROQ_B));
    when(queries.spentInPeriod(eq(filter), anyList()))
        .thenReturn(new PeriodSpend(Map.of(), Map.of()));

    var page = service.credentialsInPeriod(filter, 0, 10, "GROQ", "key-asc");

    assertThat(page.items()).hasSize(2);
    assertThat(page.items()).extracting(s -> s.balance().displayName()).containsExactly("Groq A", "Groq B");
  }

  @Test
  void orderingByPeriodSpentDescPutsTheHighestFirst() {
    var filter = new ConsumptionFilter(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-23"), false);
    when(funds.keys(anyString(), anyList())).thenReturn(List.of(GROQ_A, GROQ_B, COURSE_KEY));
    when(queries.spentInPeriod(eq(filter), anyList()))
        .thenReturn(new PeriodSpend(
            Map.of(GROQ_A.id(), new BigDecimal("1.25"), GROQ_B.id(), new BigDecimal("0.7")),
            Map.of()));

    var page = service.credentialsInPeriod(filter, 0, 10, "", "periodSpent-desc");

    assertThat(page.items()).hasSize(3);
    assertThat(page.items().get(0).periodSpentUsd()).isEqualByComparingTo("1.25");
    assertThat(page.items().get(1).periodSpentUsd()).isEqualByComparingTo("0.7");
    assertThat(page.items().get(2).periodSpentUsd()).isEqualByComparingTo("0");
  }
}
