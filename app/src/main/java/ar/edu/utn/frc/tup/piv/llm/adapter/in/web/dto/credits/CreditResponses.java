package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.credits;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Contratos distintos por audiencia; no ocultan campos ADMIN mediante condiciones de serialización. */
public final class CreditResponses {
  private CreditResponses() { }

  /** Importe estudiantil sin unidad monetaria interna.
   * @param credits dato de la proyección
   * @param exactCredits dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentAmount(String credits, String exactCredits) { }

  /** Importe administrativo respaldado por su fuente.
   * @param usd dato de la proyección
   * @param credits dato de la proyección
   * @param exactCredits dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminAmount(String usd, String credits, String exactCredits) { }

  /** Metadatos comunes versionados, sin saldos monetarios.
   * @param unit dato de la proyección
   * @param version dato de la proyección
   * @param factor dato de la proyección
   * @param exactScale dato de la proyección
   * @param rounding dato de la proyección
   * @param explanation dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Policy(String unit, String version, String factor, int exactScale, Map<String, String> rounding, String explanation) { }

  /** Política completa, no configuración editable.
   * @param common dato de la proyección
   * @param sourceUnit dato de la proyección
   * @param targetUnit dato de la proyección
   * @param formula dato de la proyección
   * @param editable dato de la proyección
   * @param effectiveFrom dato de la proyección
   * @param historicalRepresentation dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminPolicy(@JsonUnwrapped Policy common, String sourceUnit, String targetUnit, String formula, boolean editable,
      Instant effectiveFrom, String historicalRepresentation) { }

  /** Estado presupuestario, no garantía de ejecución.
   * @param scope dato de la proyección
   * @param budgetMode dato de la proyección
   * @param initializationStatus dato de la proyección
   * @param status dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Availability(String scope, String budgetMode, String initializationStatus, String status) { }

  /** Estadística física, nunca saldo de créditos.
   * @param from dato de la proyección
   * @param to dato de la proyección
   * @param recordedAttempts dato de la proyección
   * @param tokensIn dato de la proyección
   * @param tokensOut dato de la proyección
   * @param tokensTotal dato de la proyección
   * @param knownTokensIn dato de la proyección
   * @param knownTokensOut dato de la proyección
   * @param knownTokensTotal dato de la proyección
   * @param hasEstimates dato de la proyección
   * @param hasLegacyUsage dato de la proyección
   * @param partialAttempts dato de la proyección
   * @param unknownAttempts dato de la proyección
   * @param pendingAttempts dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record Usage(LocalDate from, LocalDate to, long recordedAttempts, Long tokensIn, Long tokensOut, Long tokensTotal,
      long knownTokensIn, long knownTokensOut, long knownTokensTotal, boolean hasEstimates, boolean hasLegacyUsage,
      long partialAttempts, long unknownAttempts, long pendingAttempts) { }

  /** Calidad independiente del entero visual.
   * @param hasEstimatedSettlements dato de la proyección
   * @param hasPartialSettlements dato de la proyección
   * @param pendingAttempts dato de la proyección
   * @param adjustmentBreakdownAvailable dato de la proyección
   * @param historicalCoverage dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record FinancialQuality(boolean hasEstimatedSettlements, boolean hasPartialSettlements, long pendingAttempts,
      boolean adjustmentBreakdownAvailable, String historicalCoverage) { }

  /** Resumen propio allowlisted.
   * @param courseCohortId dato de la proyección
   * @param asOf dato de la proyección
   * @param policy dato de la proyección
   * @param balance dato de la proyección
   * @param recordedTotals dato de la proyección
   * @param financialQuality dato de la proyección
   * @param availability dato de la proyección
   * @param physicalUsage dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentSummary(UUID courseCohortId, Instant asOf, Policy policy, Map<String, StudentAmount> balance,
      Map<String, StudentAmount> recordedTotals, FinancialQuality financialQuality, Availability availability, Usage physicalUsage) { }

  /** Resumen administrativo separado del estudiantil.
   * @param courseCohortId dato de la proyección
   * @param studentId dato de la proyección
   * @param asOf dato de la proyección
   * @param policy dato de la proyección
   * @param balance dato de la proyección
   * @param recordedTotals dato de la proyección
   * @param financialQuality dato de la proyección
   * @param availability dato de la proyección
   * @param physicalUsage dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminSummary(UUID courseCohortId, UUID studentId, Instant asOf, Policy policy, Map<String, AdminAmount> balance,
      Map<String, AdminAmount> recordedTotals, FinancialQuality financialQuality, Availability availability, Usage physicalUsage) { }

  /** Retención actual, sin liberaciones inventadas.
   * @param original dato de la proyección
   * @param currentHeld dato de la proyección
   * @param releasedAmount dato de la proyección
   * @param closedAt dato de la proyección
   * @param coverage dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentReservation(StudentAmount original, StudentAmount currentHeld, StudentAmount releasedAmount,
      Instant closedAt, String coverage) { }

  /** Retención administrativa, sin journal reconstruido.
   * @param original dato de la proyección
   * @param currentHeld dato de la proyección
   * @param releasedAmount dato de la proyección
   * @param closedAt dato de la proyección
   * @param coverage dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminReservation(AdminAmount original, AdminAmount currentHeld, AdminAmount releasedAmount,
      Instant closedAt, String coverage) { }

  /** Movimiento propio minimizado.
   * @param id dato de la proyección
   * @param kind dato de la proyección
   * @param occurredAt dato de la proyección
   * @param direction dato de la proyección
   * @param postedDelta dato de la proyección
   * @param reservation dato de la proyección
   * @param quality dato de la proyección
   * @param late dato de la proyección
   * @param relatedAttemptId dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentMovement(String id, String kind, Instant occurredAt, String direction, StudentAmount postedDelta,
      StudentReservation reservation, String quality, boolean late, UUID relatedAttemptId) { }

  /** Origen administrativo registrado; no payload libre.
   * @param source dato de la proyección
   * @param actorId dato de la proyección
   * @param relatedOperationId dato de la proyección
   * @param requestId dato de la proyección
   * @param traceparent dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminOrigin(String source, UUID actorId, UUID relatedOperationId, String requestId, String traceparent) { }

  /** Movimiento administrativo.
   * @param id dato de la proyección
   * @param kind dato de la proyección
   * @param occurredAt dato de la proyección
   * @param direction dato de la proyección
   * @param postedDelta dato de la proyección
   * @param reservation dato de la proyección
   * @param quality dato de la proyección
   * @param late dato de la proyección
   * @param relatedAttemptId dato de la proyección
   * @param origin dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminMovement(String id, String kind, Instant occurredAt, String direction, AdminAmount postedDelta,
      AdminReservation reservation, String quality, boolean late, UUID relatedAttemptId, AdminOrigin origin) { }

  /** Página propia contextual.
   * @param courseCohortId dato de la proyección
   * @param view dato de la proyección
   * @param asOf dato de la proyección
   * @param policy dato de la proyección
   * @param items dato de la proyección
   * @param coverage dato de la proyección
   * @param nextCursor dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record StudentHistory(UUID courseCohortId, String view, Instant asOf, Policy policy, List<StudentMovement> items,
      Map<String, String> coverage, String nextCursor) { }

  /** Página administrativa contextual.
   * @param courseCohortId dato de la proyección
   * @param studentId dato de la proyección
   * @param view dato de la proyección
   * @param asOf dato de la proyección
   * @param policy dato de la proyección
   * @param items dato de la proyección
   * @param coverage dato de la proyección
   * @param nextCursor dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AdminHistory(UUID courseCohortId, UUID studentId, String view, Instant asOf, Policy policy, List<AdminMovement> items,
      Map<String, String> coverage, String nextCursor) { }

  /** Snapshot aplicado, no catálogo de hoy.
   * @param inputUsdPer1k dato de la proyección
   * @param outputUsdPer1k dato de la proyección
   * @param source dato de la proyección
   * @param effectiveFrom dato de la proyección
   * @param effectiveTo dato de la proyección
   * @param verificationStatus dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record AppliedPrice(@JsonProperty("input_usd_per_1k") String inputUsdPer1k,
      @JsonProperty("output_usd_per_1k") String outputUsdPer1k, String source, Instant effectiveFrom,
      Instant effectiveTo, String verificationStatus) { }

  /** Uso físico con null preservado.
   * @param inputTokens dato de la proyección
   * @param outputTokens dato de la proyección
   * @param quality dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record CallUsage(Integer inputTokens, Integer outputTokens, String quality) { }

  /** Costo físico distinto del cargo estudiantil.
   * @param usd dato de la proyección
   * @param quality dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record PhysicalCost(String usd, String quality) { }

  /** Agregado por intento, sin repartir cargos fijos.
   * @param status dato de la proyección
   * @param settlementMode dato de la proyección
   * @param financialStudentId dato de la proyección
   * @param postedStudentCharge dato de la proyección
   * @param settlementCount dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record FinancialLink(String status, String settlementMode, UUID financialStudentId, AdminAmount postedStudentCharge,
      long settlementCount) { }

  /** Hecho físico persistido con referencias minimizadas.
   * @param attemptId dato de la proyección
   * @param occurredAt dato de la proyección
   * @param provider dato de la proyección
   * @param model dato de la proyección
   * @param deploymentId dato de la proyección
   * @param attemptSequence dato de la proyección
   * @param domain dato de la proyección
   * @param courseCohortId dato de la proyección
   * @param attributedUserId dato de la proyección
   * @param credentialScope dato de la proyección
   * @param usage dato de la proyección
   * @param appliedPrice dato de la proyección
   * @param physicalCost dato de la proyección
   * @param financialLink dato de la proyección
   * @param origin dato de la proyección
   * @param outcome resultado técnico
   * @param attemptState observación durable
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record PhysicalCall(UUID attemptId, Instant occurredAt, String provider, String model, UUID deploymentId,
      Integer attemptSequence, String domain, UUID courseCohortId, UUID attributedUserId, String credentialScope,
      CallUsage usage, AppliedPrice appliedPrice, PhysicalCost physicalCost, FinancialLink financialLink,
      AdminOrigin origin, String outcome, String attemptState) { }

  /** Listado durable, no buffer local.
   * @param asOf dato de la proyección
   * @param policy dato de la proyección
   * @param items dato de la proyección
   * @param coverage dato de la proyección
   * @param nextCursor dato de la proyección
   */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
  public record CallPage(Instant asOf, Policy policy, List<PhysicalCall> items, Map<String, String> coverage, String nextCursor) { }

}
