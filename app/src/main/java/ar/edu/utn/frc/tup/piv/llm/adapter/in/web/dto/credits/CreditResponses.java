package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** DTO separados por audiencia; grupos inmutables conservan el wire plano. */
public final class CreditResponses {
  /** Nombre contractual común a páginas y reservas. */
  private static final String COVERAGE_PROPERTY = "coverage";

  private CreditResponses() { }

  /** @param value importe canónico
   * @param rounding regla visual
   * @return importe propio sin USD */
  public static StudentAmount studentAmount(BigDecimal value, RoundingMode rounding) {
    var amount = CreditPresentationPolicy.convert(value, rounding);
    return amount == null ? null : new StudentAmount(amount.credits(), amount.exactCredits());
  }

  /** @param value importe canónico
   * @param rounding regla visual
   * @return importe con fuente monetaria */
  public static AdminAmount adminAmount(BigDecimal value, RoundingMode rounding) {
    var amount = CreditPresentationPolicy.convert(value, rounding);
    return amount == null ? null : new AdminAmount(EconomicMoney.format(value), amount.credits(), amount.exactCredits());
  }

  /** @param credits campo contractual
   * @param exactCredits campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record StudentAmount(@JsonProperty("credits") String credits,
      @JsonProperty("exact_credits") String exactCredits) { }

  /** @param usd campo contractual
   * @param credits campo contractual
   * @param exactCredits campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record AdminAmount(@JsonProperty("usd") String usd,
      @JsonProperty("credits") String credits,
      @JsonProperty("exact_credits") String exactCredits) { }

  /** @param unit campo contractual
   * @param version campo contractual
   * @param factor campo contractual
   * @param exactScale campo contractual
   * @param rounding campo contractual
   * @param explanation campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Policy(@JsonProperty("unit") String unit,
      @JsonProperty("version") String version,
      @JsonProperty("factor") String factor,
      @JsonProperty("exact_scale") int exactScale,
      @JsonProperty("rounding") Map<String, String> rounding,
      @JsonProperty("explanation") String explanation) { }

  /** @param sourceUnit campo contractual
   * @param targetUnit campo contractual
   * @param formula campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record PolicyFormula(@JsonProperty("source_unit") String sourceUnit,
      @JsonProperty("target_unit") String targetUnit,
      @JsonProperty("formula") String formula) { }

  /** @param common campo contractual
   * @param conversion campo contractual
   * @param editable campo contractual
   * @param effectiveFrom campo contractual
   * @param historicalRepresentation campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record AdminPolicy(@JsonUnwrapped Policy common,
      @JsonUnwrapped PolicyFormula conversion,
      @JsonProperty("editable") boolean editable,
      @JsonProperty("effective_from") Instant effectiveFrom,
      @JsonProperty("historical_representation") String historicalRepresentation) { }

  /** @param scope campo contractual
   * @param budgetMode campo contractual
   * @param initializationStatus campo contractual
   * @param status campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Availability(@JsonProperty("scope") String scope,
      @JsonProperty("budget_mode") String budgetMode,
      @JsonProperty("initialization_status") String initializationStatus,
      @JsonProperty("status") String status) { }

  /** @param from campo contractual
   * @param to campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record UsagePeriod(@JsonProperty("from") LocalDate from,
      @JsonProperty("to") LocalDate to) { }

  /** @param recordedAttempts campo contractual
   * @param tokensIn campo contractual
   * @param tokensOut campo contractual
   * @param tokensTotal campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record UsageTotals(@JsonProperty("recorded_attempts") long recordedAttempts,
      @JsonProperty("tokens_in") Long tokensIn,
      @JsonProperty("tokens_out") Long tokensOut,
      @JsonProperty("tokens_total") Long tokensTotal) { }

  /** @param knownTokensIn campo contractual
   * @param knownTokensOut campo contractual
   * @param knownTokensTotal campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record KnownUsage(@JsonProperty("known_tokens_in") long knownTokensIn,
      @JsonProperty("known_tokens_out") long knownTokensOut,
      @JsonProperty("known_tokens_total") long knownTokensTotal) { }

  /** @param hasEstimates campo contractual
   * @param hasLegacyUsage campo contractual
   * @param partialAttempts campo contractual
   * @param unknownAttempts campo contractual
   * @param pendingAttempts campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record UsageQuality(@JsonProperty("has_estimates") boolean hasEstimates,
      @JsonProperty("has_legacy_usage") boolean hasLegacyUsage,
      @JsonProperty("partial_attempts") long partialAttempts,
      @JsonProperty("unknown_attempts") long unknownAttempts,
      @JsonProperty("pending_attempts") long pendingAttempts) { }

  /** @param period campo contractual
   * @param totals campo contractual
   * @param known campo contractual
   * @param quality campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Usage(@JsonUnwrapped UsagePeriod period,
      @JsonUnwrapped UsageTotals totals,
      @JsonUnwrapped KnownUsage known,
      @JsonUnwrapped UsageQuality quality) {
    /** @return from de la proyección */
    public LocalDate from() {
      return period.from();
    }
    /** @return to de la proyección */
    public LocalDate to() {
      return period.to();
    }
    /** @return recordedAttempts de la proyección */
    public long recordedAttempts() {
      return totals.recordedAttempts();
    }
    /** @return tokensIn de la proyección */
    public Long tokensIn() {
      return totals.tokensIn();
    }
    /** @return tokensOut de la proyección */
    public Long tokensOut() {
      return totals.tokensOut();
    }
    /** @return tokensTotal de la proyección */
    public Long tokensTotal() {
      return totals.tokensTotal();
    }
    /** @return knownTokensIn de la proyección */
    public long knownTokensIn() {
      return known.knownTokensIn();
    }
    /** @return knownTokensOut de la proyección */
    public long knownTokensOut() {
      return known.knownTokensOut();
    }
    /** @return knownTokensTotal de la proyección */
    public long knownTokensTotal() {
      return known.knownTokensTotal();
    }
    /** @return hasEstimates de la proyección */
    public boolean hasEstimates() {
      return quality.hasEstimates();
    }
    /** @return hasLegacyUsage de la proyección */
    public boolean hasLegacyUsage() {
      return quality.hasLegacyUsage();
    }
    /** @return partialAttempts de la proyección */
    public long partialAttempts() {
      return quality.partialAttempts();
    }
    /** @return unknownAttempts de la proyección */
    public long unknownAttempts() {
      return quality.unknownAttempts();
    }
    /** @return pendingAttempts de la proyección */
    public long pendingAttempts() {
      return quality.pendingAttempts();
    }
  }

  /** @param hasEstimatedSettlements campo contractual
   * @param hasPartialSettlements campo contractual
   * @param pendingAttempts campo contractual
   * @param adjustmentBreakdownAvailable campo contractual
   * @param historicalCoverage campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record FinancialQuality(@JsonProperty("has_estimated_settlements") boolean hasEstimatedSettlements,
      @JsonProperty("has_partial_settlements") boolean hasPartialSettlements,
      @JsonProperty("pending_attempts") long pendingAttempts,
      @JsonProperty("adjustment_breakdown_available") boolean adjustmentBreakdownAvailable,
      @JsonProperty("historical_coverage") String historicalCoverage) { }

  /** @param courseCohortId campo contractual
   * @param asOf campo contractual
   * @param policy campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record SummaryMetadata(@JsonProperty("course_cohort_id") UUID courseCohortId,
      @JsonProperty("as_of") Instant asOf,
      @JsonProperty("policy") Policy policy) { }

  /** @param balance campo contractual
   * @param recordedTotals campo contractual
   * @param financialQuality campo contractual
   * @param availability campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record StudentFinance(@JsonProperty("balance") Map<String, StudentAmount> balance,
      @JsonProperty("recorded_totals") Map<String, StudentAmount> recordedTotals,
      @JsonProperty("financial_quality") FinancialQuality financialQuality,
      @JsonProperty("availability") Availability availability) { }

  /** @param domain dominio de IA (tutor, assistant)
   * @param used créditos descontados en ese dominio */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CategoryUsage(@JsonProperty("domain") String domain,
      @JsonProperty("used") StudentAmount used) { }

  /** @param metadata campo contractual
   * @param financial campo contractual
   * @param physicalUsage campo contractual
   * @param usageByCategory lo usado por dominio; vacío salvo en COSMETIC */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record StudentSummary(@JsonUnwrapped SummaryMetadata metadata,
      @JsonUnwrapped StudentFinance financial,
      @JsonProperty("physical_usage") Usage physicalUsage,
      @JsonProperty("usage_by_category") List<CategoryUsage> usageByCategory) {
    /** @return courseCohortId de la proyección */
    public UUID courseCohortId() {
      return metadata.courseCohortId();
    }
    /** @return asOf de la proyección */
    public Instant asOf() {
      return metadata.asOf();
    }
    /** @return policy de la proyección */
    public Policy policy() {
      return metadata.policy();
    }
    /** @return balance de la proyección */
    public Map<String, StudentAmount> balance() {
      return financial.balance();
    }
    /** @return recordedTotals de la proyección */
    public Map<String, StudentAmount> recordedTotals() {
      return financial.recordedTotals();
    }
    /** @return financialQuality de la proyección */
    public FinancialQuality financialQuality() {
      return financial.financialQuality();
    }
    /** @return availability de la proyección */
    public Availability availability() {
      return financial.availability();
    }
  }

  /** @param original campo contractual
   * @param currentHeld campo contractual
   * @param releasedAmount campo contractual
   * @param closedAt campo contractual
   * @param coverage campo contractual
   * @param state estado acreditable */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record StudentReservation(@JsonProperty("original") StudentAmount original,
      @JsonProperty("current_held") StudentAmount currentHeld,
      @JsonProperty("released_amount") StudentAmount releasedAmount,
      @JsonProperty("closed_at") Instant closedAt,
      @JsonProperty(COVERAGE_PROPERTY) String coverage, @JsonProperty("state") String state) { }

  /** @param direction campo contractual
   * @param postedDelta campo contractual
   * @param reservation campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record StudentPosting(@JsonProperty("direction") String direction,
      @JsonProperty("posted_delta") StudentAmount postedDelta,
      @JsonProperty("reservation") StudentReservation reservation) { }

  /** @param balance campo contractual
   * @param recordedTotals campo contractual
   * @param financialQuality campo contractual
   * @param availability campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record AdminFinance(@JsonProperty("balance") Map<String, AdminAmount> balance,
      @JsonProperty("recorded_totals") Map<String, AdminAmount> recordedTotals,
      @JsonProperty("financial_quality") FinancialQuality financialQuality,
      @JsonProperty("availability") Availability availability) { }

  /** @param metadata campo contractual
   * @param studentId campo contractual
   * @param financial campo contractual
   * @param physicalUsage campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record AdminSummary(@JsonUnwrapped SummaryMetadata metadata,
      @JsonProperty("student_id") UUID studentId,
      @JsonUnwrapped AdminFinance financial,
      @JsonProperty("physical_usage") Usage physicalUsage) {
    /** @return courseCohortId de la proyección */
    public UUID courseCohortId() {
      return metadata.courseCohortId();
    }
    /** @return asOf de la proyección */
    public Instant asOf() {
      return metadata.asOf();
    }
    /** @return policy de la proyección */
    public Policy policy() {
      return metadata.policy();
    }
    /** @return balance de la proyección */
    public Map<String, AdminAmount> balance() {
      return financial.balance();
    }
    /** @return recordedTotals de la proyección */
    public Map<String, AdminAmount> recordedTotals() {
      return financial.recordedTotals();
    }
    /** @return financialQuality de la proyección */
    public FinancialQuality financialQuality() {
      return financial.financialQuality();
    }
    /** @return availability de la proyección */
    public Availability availability() {
      return financial.availability();
    }
  }

  /** @param original campo contractual
   * @param currentHeld campo contractual
   * @param releasedAmount campo contractual
   * @param closedAt campo contractual
   * @param coverage campo contractual
   * @param state estado acreditable */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record AdminReservation(@JsonProperty("original") AdminAmount original,
      @JsonProperty("current_held") AdminAmount currentHeld,
      @JsonProperty("released_amount") AdminAmount releasedAmount,
      @JsonProperty("closed_at") Instant closedAt,
      @JsonProperty(COVERAGE_PROPERTY) String coverage, @JsonProperty("state") String state) { }

  /** @param direction campo contractual
   * @param postedDelta campo contractual
   * @param reservation campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record AdminPosting(@JsonProperty("direction") String direction,
      @JsonProperty("posted_delta") AdminAmount postedDelta,
      @JsonProperty("reservation") AdminReservation reservation) { }

  /** @param id campo contractual
   * @param kind campo contractual
   * @param occurredAt campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record MovementIdentity(@JsonProperty("id") String id,
      @JsonProperty("kind") String kind,
      @JsonProperty("occurred_at") Instant occurredAt) { }

  /** @param quality campo contractual
   * @param late campo contractual
   * @param relatedAttemptId campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record MovementEvidence(@JsonProperty("quality") String quality,
      @JsonProperty("late") boolean late,
      @JsonProperty("related_attempt_id") UUID relatedAttemptId) { }

  /** @param source campo contractual
   * @param actorId campo contractual
   * @param relatedOperationId campo contractual
   * @param requestId campo contractual
   * @param traceparent campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record AdminOrigin(@JsonProperty("source") String source,
      @JsonProperty("actor_id") UUID actorId,
      @JsonProperty("related_operation_id") UUID relatedOperationId,
      @JsonProperty("request_id") String requestId,
      @JsonProperty("traceparent") String traceparent) { }

  /** @param identity campo contractual
   * @param posting campo contractual
   * @param evidence campo contractual
   * @param domain dominio de IA que originó el movimiento; null si no hubo IA
   * @param source INITIAL, PROFESSOR, ADMIN o MARKET; null si no es entrada */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record StudentMovement(@JsonUnwrapped MovementIdentity identity,
      @JsonUnwrapped StudentPosting posting,
      @JsonUnwrapped MovementEvidence evidence,
      @JsonProperty("domain") String domain,
      @JsonProperty("source") String source) {
    /** @return id de la proyección */
    public String id() {
      return identity.id();
    }
    /** @return kind de la proyección */
    public String kind() {
      return identity.kind();
    }
    /** @return occurredAt de la proyección */
    public Instant occurredAt() {
      return identity.occurredAt();
    }
    /** @return direction de la proyección */
    public String direction() {
      return posting.direction();
    }
    /** @return postedDelta de la proyección */
    public StudentAmount postedDelta() {
      return posting.postedDelta();
    }
    /** @return reservation de la proyección */
    public StudentReservation reservation() {
      return posting.reservation();
    }
    /** @return quality de la proyección */
    public String quality() {
      return evidence.quality();
    }
    /** @return late de la proyección */
    public boolean late() {
      return evidence.late();
    }
    /** @return relatedAttemptId de la proyección */
    public UUID relatedAttemptId() {
      return evidence.relatedAttemptId();
    }
  }

  /** @param metadata campo contractual
   * @param view campo contractual
   * @param items campo contractual
   * @param coverage campo contractual
   * @param nextCursor campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record StudentHistory(@JsonUnwrapped SummaryMetadata metadata,
      @JsonProperty("view") String view,
      @JsonProperty("items") List<StudentMovement> items,
      @JsonProperty(COVERAGE_PROPERTY) Map<String, String> coverage,
      @JsonProperty("next_cursor") String nextCursor) { }

  /** @param identity campo contractual
   * @param posting campo contractual
   * @param evidence campo contractual
   * @param origin campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record AdminMovement(@JsonUnwrapped MovementIdentity identity,
      @JsonUnwrapped AdminPosting posting,
      @JsonUnwrapped MovementEvidence evidence,
      @JsonProperty("origin") AdminOrigin origin) {
    /** @return id de la proyección */
    public String id() {
      return identity.id();
    }
    /** @return kind de la proyección */
    public String kind() {
      return identity.kind();
    }
    /** @return occurredAt de la proyección */
    public Instant occurredAt() {
      return identity.occurredAt();
    }
    /** @return direction de la proyección */
    public String direction() {
      return posting.direction();
    }
    /** @return postedDelta de la proyección */
    public AdminAmount postedDelta() {
      return posting.postedDelta();
    }
    /** @return reservation de la proyección */
    public AdminReservation reservation() {
      return posting.reservation();
    }
    /** @return quality de la proyección */
    public String quality() {
      return evidence.quality();
    }
    /** @return late de la proyección */
    public boolean late() {
      return evidence.late();
    }
    /** @return relatedAttemptId de la proyección */
    public UUID relatedAttemptId() {
      return evidence.relatedAttemptId();
    }
  }

  /** @param metadata campo contractual
   * @param studentId campo contractual
   * @param view campo contractual
   * @param items campo contractual
   * @param coverage campo contractual
   * @param nextCursor campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record AdminHistory(@JsonUnwrapped SummaryMetadata metadata,
      @JsonProperty("student_id") UUID studentId,
      @JsonProperty("view") String view,
      @JsonProperty("items") List<AdminMovement> items,
      @JsonProperty(COVERAGE_PROPERTY) Map<String, String> coverage,
      @JsonProperty("next_cursor") String nextCursor) { }

  /** @param inputUsdPer1k campo contractual
   * @param outputUsdPer1k campo contractual
   * @param source campo contractual
   * @param effectiveFrom campo contractual
   * @param effectiveTo campo contractual
   * @param verificationStatus campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record AppliedPrice(@JsonProperty("input_usd_per_1k") String inputUsdPer1k,
      @JsonProperty("output_usd_per_1k") String outputUsdPer1k,
      @JsonProperty("source") String source,
      @JsonProperty("effective_from") Instant effectiveFrom,
      @JsonProperty("effective_to") Instant effectiveTo,
      @JsonProperty("verification_status") String verificationStatus) { }

  /** @param inputTokens campo contractual
   * @param outputTokens campo contractual
   * @param quality campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CallUsage(@JsonProperty("input_tokens") Integer inputTokens,
      @JsonProperty("output_tokens") Integer outputTokens,
      @JsonProperty("quality") String quality) { }

  /** @param usd campo contractual
   * @param quality campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record PhysicalCost(@JsonProperty("usd") String usd,
      @JsonProperty("quality") String quality) { }

  /** @param status campo contractual
   * @param settlementMode campo contractual
   * @param financialStudentId campo contractual
   * @param postedStudentCharge campo contractual
   * @param settlementCount campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record FinancialLink(@JsonProperty("status") String status,
      @JsonProperty("settlement_mode") String settlementMode,
      @JsonProperty("financial_student_id") UUID financialStudentId,
      @JsonProperty("posted_student_charge") AdminAmount postedStudentCharge,
      @JsonProperty("settlement_count") long settlementCount) { }

  /** @param attemptId campo contractual
   * @param occurredAt campo contractual
   * @param attemptSequence campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CallIdentity(@JsonProperty("attempt_id") UUID attemptId,
      @JsonProperty("occurred_at") Instant occurredAt,
      @JsonProperty("attempt_sequence") Integer attemptSequence) { }

  /** @param provider campo contractual
   * @param model campo contractual
   * @param deploymentId campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CallTarget(@JsonProperty("provider") String provider,
      @JsonProperty("model") String model,
      @JsonProperty("deployment_id") UUID deploymentId) { }

  /** @param domain campo contractual
   * @param courseCohortId campo contractual
   * @param attributedUserId campo contractual
   * @param credentialScope campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CallAttribution(@JsonProperty("domain") String domain,
      @JsonProperty("course_cohort_id") UUID courseCohortId,
      @JsonProperty("attributed_user_id") UUID attributedUserId,
      @JsonProperty("credential_scope") String credentialScope) { }

  /** @param usage campo contractual
   * @param appliedPrice campo contractual
   * @param physicalCost campo contractual
   * @param financialLink campo contractual
   * @param origin campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CallEvidence(@JsonProperty("usage") CallUsage usage,
      @JsonProperty("applied_price") AppliedPrice appliedPrice,
      @JsonProperty("physical_cost") PhysicalCost physicalCost,
      @JsonProperty("financial_link") FinancialLink financialLink,
      @JsonProperty("origin") AdminOrigin origin) { }

  /** @param outcome campo contractual
   * @param attemptState campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CallStatus(@JsonProperty("outcome") String outcome,
      @JsonProperty("attempt_state") String attemptState) { }

  /** @param identity campo contractual
   * @param target campo contractual
   * @param attribution campo contractual
   * @param evidence campo contractual
   * @param status campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record PhysicalCall(@JsonUnwrapped CallIdentity identity,
      @JsonUnwrapped CallTarget target,
      @JsonUnwrapped CallAttribution attribution,
      @JsonUnwrapped CallEvidence evidence,
      @JsonUnwrapped CallStatus status) {
    /** @return physicalCost de la proyección */
    public PhysicalCost physicalCost() {
      return evidence.physicalCost();
    }
    /** @return financialLink de la proyección */
    public FinancialLink financialLink() {
      return evidence.financialLink();
    }
    /** @return appliedPrice de la proyección */
    public AppliedPrice appliedPrice() {
      return evidence.appliedPrice();
    }
  }

  /** @param asOf campo contractual
   * @param policy campo contractual
   * @param items campo contractual
   * @param coverage campo contractual
   * @param nextCursor campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record CallPage(@JsonProperty("as_of") Instant asOf,
      @JsonProperty("policy") Policy policy,
      @JsonProperty("items") List<PhysicalCall> items,
      @JsonProperty(COVERAGE_PROPERTY) Map<String, String> coverage,
      @JsonProperty("next_cursor") String nextCursor) { }
}
