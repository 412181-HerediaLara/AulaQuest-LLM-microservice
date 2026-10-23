package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicMoney;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** DTO separados por audiencia; grupos inmutables conservan el wire plano. */
public final class CreditResponses {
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
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentAmount(String credits,
      String exactCredits) { }

  /** @param usd campo contractual
   * @param credits campo contractual
   * @param exactCredits campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminAmount(String usd,
      String credits,
      String exactCredits) { }

  /** @param unit campo contractual
   * @param version campo contractual
   * @param factor campo contractual
   * @param exactScale campo contractual
   * @param rounding campo contractual
   * @param explanation campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Policy(String unit,
      String version,
      String factor,
      int exactScale,
      Map<String, String> rounding,
      String explanation) { }

  /** @param sourceUnit campo contractual
   * @param targetUnit campo contractual
   * @param formula campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record PolicyFormula(String sourceUnit,
      String targetUnit,
      String formula) { }

  /** @param common campo contractual
   * @param conversion campo contractual
   * @param editable campo contractual
   * @param effectiveFrom campo contractual
   * @param historicalRepresentation campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminPolicy(@JsonUnwrapped Policy common,
      @JsonUnwrapped PolicyFormula conversion,
      boolean editable,
      Instant effectiveFrom,
      String historicalRepresentation) { }

  /** @param scope campo contractual
   * @param budgetMode campo contractual
   * @param initializationStatus campo contractual
   * @param status campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Availability(String scope,
      String budgetMode,
      String initializationStatus,
      String status) { }

  /** @param from campo contractual
   * @param to campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record UsagePeriod(LocalDate from,
      LocalDate to) { }

  /** @param recordedAttempts campo contractual
   * @param tokensIn campo contractual
   * @param tokensOut campo contractual
   * @param tokensTotal campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record UsageTotals(long recordedAttempts,
      Long tokensIn,
      Long tokensOut,
      Long tokensTotal) { }

  /** @param knownTokensIn campo contractual
   * @param knownTokensOut campo contractual
   * @param knownTokensTotal campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record KnownUsage(long knownTokensIn,
      long knownTokensOut,
      long knownTokensTotal) { }

  /** @param hasEstimates campo contractual
   * @param hasLegacyUsage campo contractual
   * @param partialAttempts campo contractual
   * @param unknownAttempts campo contractual
   * @param pendingAttempts campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record UsageQuality(boolean hasEstimates,
      boolean hasLegacyUsage,
      long partialAttempts,
      long unknownAttempts,
      long pendingAttempts) { }

  /** @param period campo contractual
   * @param totals campo contractual
   * @param known campo contractual
   * @param quality campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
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
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record FinancialQuality(boolean hasEstimatedSettlements,
      boolean hasPartialSettlements,
      long pendingAttempts,
      boolean adjustmentBreakdownAvailable,
      String historicalCoverage) { }

  /** @param courseCohortId campo contractual
   * @param asOf campo contractual
   * @param policy campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record SummaryMetadata(UUID courseCohortId,
      Instant asOf,
      Policy policy) { }

  /** @param balance campo contractual
   * @param recordedTotals campo contractual
   * @param financialQuality campo contractual
   * @param availability campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentFinance(Map<String, StudentAmount> balance,
      Map<String, StudentAmount> recordedTotals,
      FinancialQuality financialQuality,
      Availability availability) { }

  /** @param metadata campo contractual
   * @param financial campo contractual
   * @param physicalUsage campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentSummary(@JsonUnwrapped SummaryMetadata metadata,
      @JsonUnwrapped StudentFinance financial,
      Usage physicalUsage) {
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
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentReservation(StudentAmount original,
      StudentAmount currentHeld,
      StudentAmount releasedAmount,
      Instant closedAt,
      String coverage, String state) { }

  /** @param direction campo contractual
   * @param postedDelta campo contractual
   * @param reservation campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentPosting(String direction,
      StudentAmount postedDelta,
      StudentReservation reservation) { }

  /** @param balance campo contractual
   * @param recordedTotals campo contractual
   * @param financialQuality campo contractual
   * @param availability campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminFinance(Map<String, AdminAmount> balance,
      Map<String, AdminAmount> recordedTotals,
      FinancialQuality financialQuality,
      Availability availability) { }

  /** @param metadata campo contractual
   * @param studentId campo contractual
   * @param financial campo contractual
   * @param physicalUsage campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminSummary(@JsonUnwrapped SummaryMetadata metadata,
      UUID studentId,
      @JsonUnwrapped AdminFinance financial,
      Usage physicalUsage) {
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
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminReservation(AdminAmount original,
      AdminAmount currentHeld,
      AdminAmount releasedAmount,
      Instant closedAt,
      String coverage, String state) { }

  /** @param direction campo contractual
   * @param postedDelta campo contractual
   * @param reservation campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminPosting(String direction,
      AdminAmount postedDelta,
      AdminReservation reservation) { }

  /** @param id campo contractual
   * @param kind campo contractual
   * @param occurredAt campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record MovementIdentity(String id,
      String kind,
      Instant occurredAt) { }

  /** @param quality campo contractual
   * @param late campo contractual
   * @param relatedAttemptId campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record MovementEvidence(String quality,
      boolean late,
      UUID relatedAttemptId) { }

  /** @param source campo contractual
   * @param actorId campo contractual
   * @param relatedOperationId campo contractual
   * @param requestId campo contractual
   * @param traceparent campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminOrigin(String source,
      UUID actorId,
      UUID relatedOperationId,
      String requestId,
      String traceparent) { }

  /** @param identity campo contractual
   * @param posting campo contractual
   * @param evidence campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentMovement(@JsonUnwrapped MovementIdentity identity,
      @JsonUnwrapped StudentPosting posting,
      @JsonUnwrapped MovementEvidence evidence) {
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
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentHistory(@JsonUnwrapped SummaryMetadata metadata,
      String view,
      List<StudentMovement> items,
      Map<String, String> coverage,
      String nextCursor) { }

  /** @param identity campo contractual
   * @param posting campo contractual
   * @param evidence campo contractual
   * @param origin campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminMovement(@JsonUnwrapped MovementIdentity identity,
      @JsonUnwrapped AdminPosting posting,
      @JsonUnwrapped MovementEvidence evidence,
      AdminOrigin origin) {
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
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminHistory(@JsonUnwrapped SummaryMetadata metadata,
      UUID studentId,
      String view,
      List<AdminMovement> items,
      Map<String, String> coverage,
      String nextCursor) { }

  /** @param inputUsdPer1k campo contractual
   * @param outputUsdPer1k campo contractual
   * @param source campo contractual
   * @param effectiveFrom campo contractual
   * @param effectiveTo campo contractual
   * @param verificationStatus campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AppliedPrice(@JsonProperty("input_usd_per_1k") String inputUsdPer1k,
      @JsonProperty("output_usd_per_1k") String outputUsdPer1k,
      String source,
      Instant effectiveFrom,
      Instant effectiveTo,
      String verificationStatus) { }

  /** @param inputTokens campo contractual
   * @param outputTokens campo contractual
   * @param quality campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record CallUsage(Integer inputTokens,
      Integer outputTokens,
      String quality) { }

  /** @param usd campo contractual
   * @param quality campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record PhysicalCost(String usd,
      String quality) { }

  /** @param status campo contractual
   * @param settlementMode campo contractual
   * @param financialStudentId campo contractual
   * @param postedStudentCharge campo contractual
   * @param settlementCount campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record FinancialLink(String status,
      String settlementMode,
      UUID financialStudentId,
      AdminAmount postedStudentCharge,
      long settlementCount) { }

  /** @param attemptId campo contractual
   * @param occurredAt campo contractual
   * @param attemptSequence campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record CallIdentity(UUID attemptId,
      Instant occurredAt,
      Integer attemptSequence) { }

  /** @param provider campo contractual
   * @param model campo contractual
   * @param deploymentId campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record CallTarget(String provider,
      String model,
      UUID deploymentId) { }

  /** @param domain campo contractual
   * @param courseCohortId campo contractual
   * @param attributedUserId campo contractual
   * @param credentialScope campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record CallAttribution(String domain,
      UUID courseCohortId,
      UUID attributedUserId,
      String credentialScope) { }

  /** @param usage campo contractual
   * @param appliedPrice campo contractual
   * @param physicalCost campo contractual
   * @param financialLink campo contractual
   * @param origin campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record CallEvidence(CallUsage usage,
      AppliedPrice appliedPrice,
      PhysicalCost physicalCost,
      FinancialLink financialLink,
      AdminOrigin origin) { }

  /** @param outcome campo contractual
   * @param attemptState campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record CallStatus(String outcome,
      String attemptState) { }

  /** @param identity campo contractual
   * @param target campo contractual
   * @param attribution campo contractual
   * @param evidence campo contractual
   * @param status campo contractual */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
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
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record CallPage(Instant asOf,
      Policy policy,
      List<PhysicalCall> items,
      Map<String, String> coverage,
      String nextCursor) { }
}
