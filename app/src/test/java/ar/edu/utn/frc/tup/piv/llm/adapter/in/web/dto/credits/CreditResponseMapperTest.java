package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort.Balance;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Igualdad económica por audiencia sin reutilizar un DTO con campos ocultados. */
class CreditResponseMapperTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final ConsumptionFilter PERIOD = new ConsumptionFilter(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 23), true);

  @Test
  void negativeDebtAndShortfallAreNotAnotherChargeAndStudentNeverContainsUsd() throws Exception {
    var mapper = new CreditResponseMapper(settings(IndividualBudgetSettings.Mode.OFF));
    var summary = summary("0.5", "0.600005", "0.000002", "READY");
    var mine = mapper.student(summary, PERIOD);
    var admin = mapper.administrative(summary, PERIOD);
    assertThat(mine.balance().get("available").credits()).isEqualTo("-10001");
    assertThat(mine.balance().get("debt").exactCredits()).isEqualTo("10000.500");
    assertThat(mine.balance().get("commitment_shortfall").exactCredits()).isEqualTo("10000.700");
    assertThat(admin.balance().get("consumed").usd()).isEqualTo("0.60000500");
    mine.balance().forEach((key, value) -> assertThat(admin.balance().get(key).exactCredits()).isEqualTo(value.exactCredits()));
    var json = new ObjectMapper().findAndRegisterModules().writeValueAsString(mine);
    assertThat(json).doesNotContain("usd", "actor_id", "source_unit", "request_id", STUDENT.toString());
    assertThat(json).contains("\"tokens_total\":null", "\"settlement_adjustments\":null");
    assertThat(mine.physicalUsage().knownTokensTotal()).isEqualTo(30);
    assertThat(mine.availability().status()).isEqualTo("NOT_ENFORCED");
  }

  @Test
  void budgetModeDoesNotPromisePricingOrExecutionAndPositiveDustCanDisplayZero() {
    var enforce = new CreditResponseMapper(settings(IndividualBudgetSettings.Mode.ENFORCE));
    assertThat(enforce.student(summary("1", "0", "0", "UNINITIALIZED"), PERIOD).availability().status())
        .isEqualTo("INITIALIZATION_REQUIRED");
    assertThat(enforce.student(summary("1", "0", "0", "PENDING_POOL"), PERIOD).availability().status())
        .isEqualTo("PENDING_COURSE_POOL");
    assertThat(enforce.student(summary("1", "1", "0", "READY"), PERIOD).availability().status())
        .isEqualTo("INSUFFICIENT_BUDGET");
    var dust = enforce.student(summary("1", "0.99999999", "0", "READY"), PERIOD);
    assertThat(dust.balance().get("available").credits()).isEqualTo("0");
    assertThat(dust.availability().status()).isEqualTo("CHECK_ON_REQUEST");
    var observe = new CreditResponseMapper(settings(IndividualBudgetSettings.Mode.OBSERVE));
    assertThat(observe.student(summary("1", "0", "0", "READY"), PERIOD).availability().budgetMode()).isEqualTo("OBSERVE");
  }

  @Test
  void reservesAreNotPostedMovementsAndAdministrativeOriginIsNotSerializedToStudent() throws Exception {
    var row = new CreditReadModel.Movement("request:test", Instant.now(), "REQUEST_ENVELOPE", new CreditReadModel.Posting(null,
        BigDecimal.ONE, BigDecimal.ZERO, Instant.now(), "CLOSED"), new CreditReadModel.MovementEvidence("CURRENT_STATE", false,
        new CreditReadModel.Origin(UUID.randomUUID(), UUID.randomUUID(), "source", UUID.randomUUID(), "private-request", "trace")),
        "evaluator");
    var page = new CreditReadModel.History(Instant.now(), List.of(row), null);
    var query = new CreditHistoryQuery(COURSE, STUDENT, CreditHistoryQuery.View.RESERVATIONS, null,
        new CreditHistoryQuery.Page(null, 20), new CreditHistoryQuery.References(null, null));
    var mine = CreditResponseMapper.studentHistory(page, query);
    var admin = CreditResponseMapper.administrativeHistory(page, query);
    assertThat(mine.items().getFirst().postedDelta()).isNull();
    assertThat(mine.items().getFirst().reservation().releasedAmount()).isNull();
    assertThat(admin.items().getFirst().reservation().original().usd()).isEqualTo("1.00000000");
    assertThat(mine.items().getFirst().reservation().state()).isEqualTo("CLOSED");
    assertThat(admin.items().getFirst().reservation().state()).isEqualTo("CLOSED");
    assertThat(new ObjectMapper().findAndRegisterModules().writeValueAsString(mine))
        .doesNotContain("usd", "private-request", "actor_id", "\"origin\":");
  }

  @Test
  void studentMovementCarriesPersistedDomainAndExplicitNullWithoutInventingOne() throws Exception {
    var origin = new CreditReadModel.Origin(null, UUID.randomUUID(), "FIXED_OPERATION", null, "private-request", "trace");
    var consumption = new CreditReadModel.Movement("fixed:1", Instant.now(), "CONSUMPTION", new CreditReadModel.Posting(
        new BigDecimal("-0.01"), null, null, null, null), new CreditReadModel.MovementEvidence("LEGACY_FIXED", false, origin), "tutor");
    var allocation = new CreditReadModel.Movement("allocation:1", Instant.now(), "TOP_UP", new CreditReadModel.Posting(
        BigDecimal.ONE, null, null, null, null), new CreditReadModel.MovementEvidence("RECORDED", false,
        new CreditReadModel.Origin(null, null, "ADMIN_TOP_UP", UUID.randomUUID(), null, null)), null);
    var query = new CreditHistoryQuery(COURSE, STUDENT, CreditHistoryQuery.View.MOVEMENTS, null,
        new CreditHistoryQuery.Page(null, 20), new CreditHistoryQuery.References(null, null));
    var page = new CreditReadModel.History(Instant.now(), List.of(consumption, allocation), null);
    var mine = CreditResponseMapper.studentHistory(page, query);
    assertThat(mine.items()).extracting(CreditResponses.StudentMovement::domain).containsExactly("tutor", null);
    var json = new ObjectMapper().findAndRegisterModules().writeValueAsString(mine);
    assertThat(json).contains("\"domain\":\"tutor\"", "\"domain\":null").doesNotContain("FIXED_OPERATION", "private-request");
    assertThat(new ObjectMapper().findAndRegisterModules().writeValueAsString(CreditResponseMapper.administrativeHistory(page, query)))
        .doesNotContain("\"domain\"");
  }

  @Test
  void studentSummaryPublishesUsageByCategoryOnlyWhenTheReadModelHasIt() throws Exception {
    var mapper = new CreditResponseMapper(settings(IndividualBudgetSettings.Mode.OFF));
    var ledger = summary("1", "0", "0", "READY");
    assertThat(mapper.student(ledger, PERIOD).usageByCategory()).isEmpty();
    var cosmetic = new CreditReadModel.Summary(ledger.account(), ledger.asOf(), ledger.finance(), ledger.usage(),
        List.of(new CreditReadModel.CategoryUsage("assistant", new BigDecimal("0.02")),
            new CreditReadModel.CategoryUsage("tutor", new BigDecimal("0.09000001"))));
    var mine = mapper.student(cosmetic, PERIOD);
    assertThat(mine.usageByCategory()).extracting(CreditResponses.CategoryUsage::domain).containsExactly("assistant", "tutor");
    assertThat(mine.usageByCategory().get(1).used().credits()).isEqualTo("9000");
    var json = new ObjectMapper().findAndRegisterModules().writeValueAsString(mine);
    assertThat(json).contains("\"usage_by_category\":[{\"domain\":\"assistant\",\"used\":{\"credits\":\"2000\"")
        .doesNotContain("usd");
  }

  @Test
  void studentMovementSourceNamesTheOriginOfEveryInflowAndStaysNullOtherwise() {
    assertThat(CreditResponseMapper.movementSource("AUTO_INITIAL")).isEqualTo("INITIAL");
    assertThat(CreditResponseMapper.movementSource("PROFESSOR_ASSIGNMENT")).isEqualTo("PROFESSOR");
    assertThat(CreditResponseMapper.movementSource("PROFESSOR_TOP_UP")).isEqualTo("PROFESSOR");
    assertThat(CreditResponseMapper.movementSource("ADMIN_POOL")).isEqualTo("ADMIN");
    assertThat(CreditResponseMapper.movementSource("ADMIN_TOP_UP")).isEqualTo("ADMIN");
    assertThat(CreditResponseMapper.movementSource("MARKET_PURCHASE")).isEqualTo("MARKET");
    assertThat(CreditResponseMapper.movementSource("MARKET_WITHDRAWAL")).isEqualTo("MARKET");
    assertThat(CreditResponseMapper.movementSource("COSMETIC_USAGE")).isNull();
    assertThat(CreditResponseMapper.movementSource("PROVIDER_COST_SETTLEMENT")).isNull();
    assertThat(CreditResponseMapper.movementSource(null)).isNull();
    var purchase = new CreditReadModel.Movement("allocation:2", Instant.now(), "ALLOCATION", new CreditReadModel.Posting(
        new BigDecimal("0.05"), null, null, null, null), new CreditReadModel.MovementEvidence("RECORDED", false,
        new CreditReadModel.Origin(null, null, "MARKET_PURCHASE", null, null, null)), null);
    var query = new CreditHistoryQuery(COURSE, STUDENT, CreditHistoryQuery.View.MOVEMENTS, null,
        new CreditHistoryQuery.Page(null, 20), new CreditHistoryQuery.References(null, null));
    var mine = CreditResponseMapper.studentHistory(new CreditReadModel.History(Instant.now(), List.of(purchase), null), query);
    assertThat(mine.items().getFirst().source()).isEqualTo("MARKET");
  }

  @Test
  void physicalPriceIsHistoricalAndFinancialChargesAreNotAssumedFromUserScopeOrProviderCost() {
    Instant at = Instant.parse("2026-10-01T00:00:00Z");
    var price = new CreditReadModel.Price(new BigDecimal("0.010000"), new BigDecimal("0.020000"), "fixture-snapshot", at);
    var evidence = new CreditReadModel.Physical(new CreditReadModel.UsageEvidence(100, 50, "REPORTED"),
        new CreditReadModel.CostEvidence(new BigDecimal("0.002"), "CALCULATED", "VALID", "OBSERVED"));
    var rows = List.of(new CreditReadModel.Link("PROVIDER_COST", STUDENT, new BigDecimal("0.001"), 2),
        new CreditReadModel.Link("FIXED", STUDENT, null, 0), new CreditReadModel.Link("PROVIDER_COST", null, null, 1),
        new CreditReadModel.Link(null, null, null, 0));
    var calls = rows.stream().map(link -> new CreditReadModel.Call(UUID.randomUUID(), at, 2,
        new CreditReadModel.Attribution("tutor", STUDENT, COURSE),
        new CreditReadModel.CallEvidence(new CreditReadModel.Target("fixture", "model", UUID.randomUUID(), "USER"), price, evidence,
        link, new CreditReadModel.Origin(UUID.randomUUID(), UUID.randomUUID(), "AI_CALL_LOG", null, "request", null)))).toList();
    var result = CreditResponseMapper.calls(new CreditReadModel.Calls(at, calls, null));
    assertThat(result.items()).extracting(call -> call.financialLink().status())
        .containsExactly("LINKED", "LOGICAL_ONLY", "NON_STUDENT_ACCOUNT", "UNLINKED");
    var linked = result.items().getFirst();
    assertThat(linked.physicalCost().usd()).isEqualTo("0.00200000");
    assertThat(linked.financialLink().postedStudentCharge().usd()).isEqualTo("0.00100000");
    assertThat(linked.appliedPrice().effectiveFrom()).isEqualTo(at);
    assertThat(linked.appliedPrice().verificationStatus()).isEqualTo("NOT_RECORDED");
    assertThat(linked.appliedPrice().effectiveTo()).isNull();
    assertThat(result.items().get(1).financialLink().postedStudentCharge()).isNull();
    assertThat(result.policy()).isEqualTo(CreditResponseMapper.policy());
  }

  private static CreditReadModel.Summary summary(String allocation, String consumed, String held, String initialization) {
    return new CreditReadModel.Summary(new CreditReadModel.Account(COURSE, STUDENT), Instant.now(),
        new CreditReadModel.Finance(new Balance(new BigDecimal(allocation), BigDecimal.ZERO,
            new BigDecimal(consumed), new BigDecimal(held), true), initialization,
        new CreditReadModel.FinancialEvidence(BigDecimal.ZERO, null, false, true, 1)),
        new CreditReadModel.Usage(new CreditReadModel.Tokens(2, 10L, null, 10, 20), new CreditReadModel.UsageFlags(true, false, 1, 0, 1)));
  }

  private static IndividualBudgetSettings settings(IndividualBudgetSettings.Mode mode) {
    UUID id = UUID.randomUUID();
    var binding = new IndividualBudgetSettings.PriceBinding(id, id, "0".repeat(64), "ai_model_price:" + id,
        new IndividualBudgetSettings.TokenLimits(100, 10, IndividualBudgetSettings.TokenBound.BYTE_BPE));
    return new IndividualBudgetSettings(mode, BigDecimal.ONE, BigDecimal.ZERO,
        new IndividualBudgetSettings.Activation(Instant.EPOCH, "synthetic", Set.of(COURSE)), List.of(binding));
  }
}
