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

/** Proyecciones por audiencia sin cambiar admisión ni cotizar proveedores. */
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
  /** Inicialización todavía no registrada. */
  private static final String UNINITIALIZED = "UNINITIALIZED";
  /** Inicialización pendiente por capacidad de bolsa. */
  private static final String PENDING_POOL = "PENDING_POOL";
  /** Conversión de un efecto firmado sobre el saldo contabilizado. */
  private static final String POSTED = "posted";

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
    return new CreditResponses.AdminPolicy(policy(), new CreditResponses.PolicyFormula("USD", "CREDITS",
        "exact_credits = usd * 100000"), false, null, "DERIVED_WITH_CREDITS_V1");
  }

  /** @param summary modelo interno
   * @param period período físico
   * @return contrato propio sin datos ADMIN */
  public CreditResponses.StudentSummary student(CreditReadModel.Summary summary, ConsumptionFilter period) {
    return new CreditResponses.StudentSummary(new CreditResponses.SummaryMetadata(summary.account().course(), summary.asOf(),
        policy()), new CreditResponses.StudentFinance(project(balance(summary), CreditResponseMapper::studentAmount),
        project(totals(summary), CreditResponseMapper::studentAmount), quality(summary.finance()), availability(summary)),
        physicalUsage(summary.usage(), period), summary.categories().stream().map(category -> new CreditResponses.CategoryUsage(
            category.domain(), CreditResponses.studentAmount(category.usedUsd(), RoundingMode.DOWN))).toList());
  }

  /** Origen público de una entrada, sacado de student_ai_allocation.source;
   * null para usos, reservas y asientos del ledger.
   * @param source origen persistido
   * @return INITIAL, PROFESSOR, ADMIN, MARKET o null */
  static String movementSource(String source) {
    if (source == null) {
      return null;
    }
    return switch (source) {
      case "AUTO_INITIAL" -> "INITIAL";
      case "PROFESSOR_ASSIGNMENT", "PROFESSOR_TOP_UP" -> "PROFESSOR";
      case "ADMIN_POOL", "ADMIN_TOP_UP" -> "ADMIN";
      case "MARKET_PURCHASE", "MARKET_WITHDRAWAL" -> "MARKET";
      default -> null;
    };
  }

  /** @param summary modelo interno
   * @param period período físico
   * @return contrato ADMIN con los mismos créditos */
  public CreditResponses.AdminSummary administrative(CreditReadModel.Summary summary, ConsumptionFilter period) {
    return new CreditResponses.AdminSummary(new CreditResponses.SummaryMetadata(summary.account().course(), summary.asOf(),
        policy()), summary.account().student(), monetaryFinance(summary), physicalUsage(summary.usage(), period));
  }

  /** @param page página propia
   * @param query cuenta y vista
   * @return solo campos propios */
  public static CreditResponses.StudentHistory studentHistory(CreditReadModel.History page, CreditHistoryQuery query) {
    return new CreditResponses.StudentHistory(new CreditResponses.SummaryMetadata(query.course(), page.asOf(), policy()),
        query.view().name(), page.items().stream().map(CreditResponseMapper::studentMovement).toList(), COVERAGE, page.nextCursor());
  }

  /** @param page página administrativa
   * @param query cuenta y vista
   * @return datos administrativos auditados */
  public static CreditResponses.AdminHistory administrativeHistory(CreditReadModel.History page, CreditHistoryQuery query) {
    return new CreditResponses.AdminHistory(new CreditResponses.SummaryMetadata(query.course(), page.asOf(), policy()),
        query.student(), query.view().name(), page.items().stream().map(CreditResponseMapper::adminMovement).toList(), COVERAGE,
        page.nextCursor());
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
    } else if (UNINITIALIZED.equals(finance.initialization())) {
      status = "INITIALIZATION_REQUIRED";
    } else if (PENDING_POOL.equals(finance.initialization())) {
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

  /** @param usage hechos físicos
   * @param period período
   * @return estadística sin derivar cargos */
  public static CreditResponses.Usage physicalUsage(CreditReadModel.Usage usage, ConsumptionFilter period) {
    Long total = usage.input() == null || usage.output() == null ? null : Math.addExact(usage.input(), usage.output());
    return new CreditResponses.Usage(new CreditResponses.UsagePeriod(period.from(), period.to()),
        new CreditResponses.UsageTotals(usage.attempts(), usage.input(), usage.output(), total),
        new CreditResponses.KnownUsage(usage.knownInput(), usage.knownOutput(), Math.addExact(usage.knownInput(),
        usage.knownOutput())), new CreditResponses.UsageQuality(usage.estimates(), usage.legacy(), usage.partial(), usage.unknown(),
        usage.pending()));
  }

  private static <T> Map<String, T> project(Map<String, BigDecimal> source, BiFunction<String, BigDecimal, T> mapper) {
    var result = new LinkedHashMap<String, T>();
    source.forEach((key, value) -> result.put(key, mapper.apply(key, value)));
    return Collections.unmodifiableMap(result);
  }

  private static CreditResponses.StudentAmount studentAmount(String field, BigDecimal value) {
    return CreditResponses.studentAmount(value, rounding(field));
  }

  private static CreditResponses.AdminAmount adminAmount(String field, BigDecimal value) {
    return CreditResponses.adminAmount(value, rounding(field));
  }

  /** @param summary estado canónico
   * @return campos monetarios compatibles con ADMIN y docente autorizado */
  public CreditResponses.AdminFinance monetaryFinance(CreditReadModel.Summary summary) {
    return new CreditResponses.AdminFinance(project(balance(summary), CreditResponseMapper::adminAmount),
        project(totals(summary), CreditResponseMapper::adminAmount), quality(summary.finance()), availability(summary));
  }

  /** @param row asiento o reserva
   * @return efecto financiero sin datos de auditoría administrativos */
  public static CreditResponses.AdminPosting monetaryPosting(CreditReadModel.Movement row) {
    var reservation = row.original() == null ? null : new CreditResponses.AdminReservation(
        adminAmount("original", row.original()), adminAmount("held", row.held()), null, row.closedAt(),
        "RELEASE_AMOUNT_NOT_RECORDED", row.posting().reservationState());
    return new CreditResponses.AdminPosting(CreditPresentationPolicy.direction(row.posted()),
        adminAmount(POSTED, row.posted()), reservation);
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
        "RELEASE_AMOUNT_NOT_RECORDED", row.posting().reservationState());
    return new CreditResponses.StudentMovement(new CreditResponses.MovementIdentity(row.id(), row.kind(), row.at()),
        new CreditResponses.StudentPosting(CreditPresentationPolicy.direction(row.posted()), studentAmount(POSTED, row.posted()),
        reservation), new CreditResponses.MovementEvidence(row.quality(), row.late(), row.origin().attempt()), row.domain(),
        movementSource(row.origin().source()));
  }

  private static CreditResponses.AdminMovement adminMovement(CreditReadModel.Movement row) {
    var reservation = row.original() == null ? null : new CreditResponses.AdminReservation(
        adminAmount("original", row.original()), adminAmount("held", row.held()), null, row.closedAt(),
        "RELEASE_AMOUNT_NOT_RECORDED", row.posting().reservationState());
    return new CreditResponses.AdminMovement(new CreditResponses.MovementIdentity(row.id(), row.kind(), row.at()),
        new CreditResponses.AdminPosting(CreditPresentationPolicy.direction(row.posted()), adminAmount(POSTED, row.posted()),
        reservation), new CreditResponses.MovementEvidence(row.quality(), row.late(), row.origin().attempt()), origin(row.origin()));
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
    return new CreditResponses.PhysicalCall(new CreditResponses.CallIdentity(call.id(), call.at(), call.sequence()),
        new CreditResponses.CallTarget(call.target().provider(), call.target().model(), call.target().deployment()),
        new CreditResponses.CallAttribution(call.domain(), call.course(), call.attributedUser(), call.target().credentialScope()),
        new CreditResponses.CallEvidence(new CreditResponses.CallUsage(call.physical().input(), call.physical().output(),
        call.physical().quality()), applied,
        new CreditResponses.PhysicalCost(call.physical().cost() == null ? null : EconomicMoney.format(call.physical().cost()),
            call.physical().costQuality()), new CreditResponses.FinancialLink(status, link.mode(), link.student(),
        adminAmount(POSTED, link.posted()), link.count()), origin(call.origin())),
        new CreditResponses.CallStatus(call.physical().outcome(), call.physical().attemptState()));
  }
}
