package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.configuration.IndividualBudgetSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiFunction;
import org.springframework.stereotype.Component;

/** Un cálculo compartido, dos allowlists de salida. No cambia admisión ni cotiza proveedores. */
@Component
public final class CreditResponseMapper {
  /** Explicación sin importes monetarios, copiable por la pantalla estudiantil. */
  private static final String EXPLANATION = "Los créditos representan tu presupuesto de asistencia, no tokens físicos. "
      + "Las reservas protegen saldo antes de conocer el consumo definitivo. La evidencia posterior puede producir ajustes "
      + "y deuda excepcional. Los enteros son una representación: consultá el detalle exacto. "
      + "Las operaciones institucionales excluidas no descuentan tu presupuesto.";
  /** Cobertura común, no certificación de actividad no registrada. */
  private static final Map<String, String> COVERAGE = Map.of(
      "financial", "CANONICAL_FINANCIAL_RECORDS", "physical", "PERSISTED_ATTRIBUTED_ATTEMPTS",
      "reservations", "CURRENT_STATE_NOT_FULL_RELEASE_JOURNAL", "pagination", "PER_PAGE_MVCC_NOT_FROZEN_HISTORY");
  /** Modo existente, sin nuevos flags. */
  private final IndividualBudgetSettings settings;

  /** @param settingsParam política de admisión existente, solo lectura */
  public CreditResponseMapper(IndividualBudgetSettings settingsParam) {
    settings = settingsParam;
  }

  /** @return metadatos comunes inmutables */
  public static CreditResponses.Policy policy() {
    return new CreditResponses.Policy(CreditPresentationPolicy.UNIT, CreditPresentationPolicy.VERSION,
        CreditPresentationPolicy.FACTOR.toPlainString(), CreditPresentationPolicy.EXACT_SCALE,
        Map.of("available", "FLOOR", "amounts", "DOWN", "debt", "CEILING"), EXPLANATION);
  }

  /** @return fórmula administrativa; no inventa fecha de activación */
  public static CreditResponses.AdminPolicy administrativePolicy() {
    return new CreditResponses.AdminPolicy(policy(), "USD", "CREDITS", "exact_credits = usd * 100000",
        false, null, "DERIVED_WITH_CREDITS_V1");
  }

  /** @param summary modelo interno
   * @param period período físico
   * @return contrato propio sin datos ADMIN */
  public CreditResponses.StudentSummary student(CreditReadModel.Summary summary, ConsumptionFilter period) {
    return new CreditResponses.StudentSummary(summary.account().course(), summary.asOf(), policy(),
        project(balance(summary), CreditResponseMapper::studentAmount), project(totals(summary), CreditResponseMapper::studentAmount),
        quality(summary.finance()), availability(summary), usage(summary.usage(), period));
  }

  /** @param summary modelo interno
   * @param period período físico
   * @return contrato ADMIN con los mismos créditos */
  public CreditResponses.AdminSummary administrative(CreditReadModel.Summary summary, ConsumptionFilter period) {
    return new CreditResponses.AdminSummary(summary.account().course(), summary.account().student(), summary.asOf(), policy(),
        project(balance(summary), CreditResponseMapper::adminAmount), project(totals(summary), CreditResponseMapper::adminAmount),
        quality(summary.finance()), availability(summary), usage(summary.usage(), period));
  }

  /** @param page página propia
   * @param query cuenta y vista
   * @return solo campos propios */
  public static CreditResponses.StudentHistory studentHistory(CreditReadModel.History page, CreditHistoryQuery query) {
    return new CreditResponses.StudentHistory(query.course(), query.view().name(), page.asOf(), policy(),
        page.items().stream().map(CreditResponseMapper::studentMovement).toList(), COVERAGE, page.nextCursor());
  }

  /** @param page página administrativa
   * @param query cuenta y vista
   * @return datos administrativos auditados */
  public static CreditResponses.AdminHistory administrativeHistory(CreditReadModel.History page, CreditHistoryQuery query) {
    return new CreditResponses.AdminHistory(query.course(), query.student(), query.view().name(), page.asOf(), policy(),
        page.items().stream().map(CreditResponseMapper::adminMovement).toList(), COVERAGE, page.nextCursor());
  }

  /** @param page página física
   * @return evidencia administrativa minimizada */
  public static CreditResponses.CallPage calls(CreditReadModel.Calls page) {
    return new CreditResponses.CallPage(page.asOf(), policy(),
        page.items().stream().map(CreditResponseMapper::physicalCall).toList(), COVERAGE, page.nextCursor());
  }

  private CreditResponses.Availability availability(CreditReadModel.Summary summary) {
    var finance = summary.finance();
    String mode = settings.enforces(summary.account().course()) ? "ENFORCE"
        : settings.mode() == IndividualBudgetSettings.Mode.OBSERVE ? "OBSERVE" : "OFF";
    String status;
    if (!"ENFORCE".equals(mode)) {
      status = "NOT_ENFORCED";
    } else if ("UNINITIALIZED".equals(finance.initialization())) {
      status = "INITIALIZATION_REQUIRED";
    } else if ("PENDING_POOL".equals(finance.initialization())) {
      status = "PENDING_COURSE_POOL";
    } else {
      status = finance.balance().availableUsd().compareTo(settings.minimumAvailableUsd()) <= 0
          ? "INSUFFICIENT_BUDGET" : "CHECK_ON_REQUEST";
    }
    return new CreditResponses.Availability("SYSTEM_PAID_ASSISTANCE", mode, finance.initialization(), status);
  }

  private static Map<String, BigDecimal> balance(CreditReadModel.Summary summary) {
    var balance = summary.finance().balance();
    BigDecimal consumed = balance.historicalDebitUsd().add(balance.settledUsd());
    var result = new LinkedHashMap<String, BigDecimal>();
    result.put("allocated", balance.allocatedUsd());
    result.put("consumed", consumed);
    result.put("reserved", balance.reservedUsd());
    result.put("available", balance.availableUsd());
    result.put("debt", consumed.subtract(balance.allocatedUsd()).max(BigDecimal.ZERO));
    result.put("commitment_shortfall", balance.availableUsd().negate().max(BigDecimal.ZERO));
    return result;
  }

  private static Map<String, BigDecimal> totals(CreditReadModel.Summary summary) {
    var finance = summary.finance();
    var result = new LinkedHashMap<String, BigDecimal>();
    result.put("historical_consumption", finance.balance().historicalDebitUsd());
    result.put("settled_consumption", finance.balance().settledUsd());
    result.put("top_ups", finance.topUps());
    result.put("settlement_adjustments", finance.adjustments());
    return result;
  }

  private static CreditResponses.FinancialQuality quality(CreditReadModel.Finance finance) {
    return new CreditResponses.FinancialQuality(finance.estimated(), finance.partial(), finance.pending(),
        finance.adjustments() != null, "HISTORICAL_DEBIT_CONSOLIDATED_WHEN_PRESENT");
  }

  private static CreditResponses.Usage usage(CreditReadModel.Usage usage, ConsumptionFilter period) {
    Long total = usage.input() == null || usage.output() == null ? null : Math.addExact(usage.input(), usage.output());
    return new CreditResponses.Usage(period.from(), period.to(), usage.attempts(), usage.input(), usage.output(), total,
        usage.knownInput(), usage.knownOutput(), Math.addExact(usage.knownInput(), usage.knownOutput()),
        usage.estimates(), usage.legacy(), usage.partial(), usage.unknown(), usage.pending());
  }

  private static <T> Map<String, T> project(Map<String, BigDecimal> source, BiFunction<String, BigDecimal, T> mapper) {
    var result = new LinkedHashMap<String, T>();
    source.forEach((key, value) -> result.put(key, mapper.apply(key, value)));
    return Collections.unmodifiableMap(result);
  }

  private static CreditResponses.StudentAmount studentAmount(String field, BigDecimal value) {
    var amount = CreditPresentationPolicy.convert(value, rounding(field));
    return amount == null ? null : new CreditResponses.StudentAmount(amount.credits(), amount.exactCredits());
  }

  private static CreditResponses.AdminAmount adminAmount(String field, BigDecimal value) {
    var amount = CreditPresentationPolicy.convert(value, rounding(field));
    return amount == null ? null : new CreditResponses.AdminAmount(EconomicMoney.format(value), amount.credits(), amount.exactCredits());
  }

  private static RoundingMode rounding(String field) {
    return switch (field) {
      case "available" -> RoundingMode.FLOOR;
      case "debt", "commitment_shortfall" -> RoundingMode.CEILING;
      default -> RoundingMode.DOWN;
    };
  }

  private static CreditResponses.StudentMovement studentMovement(CreditReadModel.Movement row) {
    var reservation = row.original() == null ? null : new CreditResponses.StudentReservation(
        studentAmount("original", row.original()), studentAmount("held", row.held()), null, row.closedAt(),
        "RELEASE_AMOUNT_NOT_RECORDED");
    return new CreditResponses.StudentMovement(row.id(), row.kind(), row.at(), CreditPresentationPolicy.direction(row.posted()),
        studentAmount("posted", row.posted()), reservation, row.quality(), row.late(), row.origin().attempt());
  }

  private static CreditResponses.AdminMovement adminMovement(CreditReadModel.Movement row) {
    var reservation = row.original() == null ? null : new CreditResponses.AdminReservation(
        adminAmount("original", row.original()), adminAmount("held", row.held()), null, row.closedAt(),
        "RELEASE_AMOUNT_NOT_RECORDED");
    return new CreditResponses.AdminMovement(row.id(), row.kind(), row.at(), CreditPresentationPolicy.direction(row.posted()),
        adminAmount("posted", row.posted()), reservation, row.quality(), row.late(), row.origin().attempt(), origin(row.origin()));
  }

  private static CreditResponses.AdminOrigin origin(CreditReadModel.Origin origin) {
    return new CreditResponses.AdminOrigin(origin.source(), origin.actor(), origin.operation(), origin.requestId(), origin.traceparent());
  }

  private static CreditResponses.PhysicalCall physicalCall(CreditReadModel.Call call) {
    var price = call.price();
    var applied = price.input() == null ? null : new CreditResponses.AppliedPrice(price.input().toPlainString(),
        price.output().toPlainString(), price.source(), price.effectiveFrom(), null, "NOT_RECORDED");
    var link = call.link();
    String status = link.mode() == null ? "UNLINKED" : "FIXED".equals(link.mode()) ? "LOGICAL_ONLY"
        : link.student() == null ? "NON_STUDENT_ACCOUNT" : "LINKED";
    return new CreditResponses.PhysicalCall(call.id(), call.at(), call.target().provider(), call.target().model(),
        call.target().deployment(), call.sequence(), call.domain(), call.course(), call.attributedUser(), call.target().credentialScope(),
        new CreditResponses.CallUsage(call.physical().input(), call.physical().output(), call.physical().quality()), applied,
        new CreditResponses.PhysicalCost(call.physical().cost() == null ? null : EconomicMoney.format(call.physical().cost()),
            call.physical().costQuality()),
        new CreditResponses.FinancialLink(status, link.mode(), link.student(), adminAmount("posted", link.posted()), link.count()),
        origin(call.origin()), call.physical().outcome(), call.physical().attemptState());
  }
}
