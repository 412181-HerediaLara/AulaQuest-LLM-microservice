package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditEvent;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort.AuditPage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLimitPolicyPort;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** DTOs de cable compartidos por la API de curso de calibración. */
public final class CalibrationWireDtos {

  private CalibrationWireDtos() { }

  /** @param policy política de límites
   * @return el DTO de frontera */
  public static CalibrationLimitsResponse limits(
      CalibrationLimitPolicyPort.LimitPolicy policy) {
    var limits = policy.limits();
    return new CalibrationLimitsResponse(policy.policyId(), policy.courseId(),
        policy.effectiveFrom(), policy.effectiveTo(),
        new LimitsRequest(limits.maxSkillCount(), limits.maxSkillBytes(),
            limits.maxContextTokens(), limits.maxRequestsPerWindow(), limits.windowSeconds()));
  }

  /** @param page página de auditoría
   * @return el DTO de frontera */
  public static AuditPageResponse auditPage(AuditPage page) {
    return new AuditPageResponse(page.events().stream().map(CalibrationWireDtos::auditItem).toList(),
        page.page(), page.size(), page.totalElements());
  }

  private static AuditItem auditItem(AuditEvent event) {
    var metadata = event.metadata();
    return new AuditItem(event.eventId(), metadata.scope().courseId(),
        metadata.scope().challengeId(), metadata.scope().calibrationRunId(),
        metadata.actor().actorId(), metadata.actor().actorRole(),
        metadata.action().action(), metadata.action().reasonCode(),
        metadata.correlation().requestId(), metadata.correlation().traceparent(),
        metadata.evidence().safeDetails(), metadata.evidence().occurredAt());
  }

  /** Límites de skills y de peticiones.
   * @param maxSkillCount máximo de skills
   * @param maxSkillBytes bytes agregados de skills
   * @param maxContextTokens tokens de contexto
   * @param maxRequestsPerWindow peticiones por ventana
   * @param windowSeconds duración de la ventana de límite */
  public record LimitsRequest(
      @JsonProperty("max_skill_count") Integer maxSkillCount,
      @JsonProperty("max_skill_bytes") Long maxSkillBytes,
      @JsonProperty("max_context_tokens") Long maxContextTokens,
      @JsonProperty("max_requests_per_window") Integer maxRequestsPerWindow,
      @JsonProperty("window_seconds") Integer windowSeconds) { }

  /** Versión de política con su intervalo efectivo y sus umbrales.
   * @param policyId identificador de la política
   * @param courseId alcance del curso; nulo es global
   * @param effectiveFrom inicio del intervalo
   * @param effectiveTo fin opcional del intervalo
   * @param limits umbrales configurados */
  public record CalibrationLimitsResponse(
      @JsonProperty("policy_id") UUID policyId,
      @JsonProperty("course_id") UUID courseId,
      @JsonProperty("effective_from") Instant effectiveFrom,
      @JsonProperty("effective_to") Instant effectiveTo,
      @JsonProperty("limits") LimitsRequest limits) { }

  /** Proyección segura de una página de auditoría.
   * @param items eventos minimizados
   * @param page número de página base cero
   * @param size tamaño de página
   * @param totalElements total de eventos coincidentes */
  public record AuditPageResponse(
      List<AuditItem> items,
      @JsonProperty("page") int page,
      @JsonProperty("size") int size,
      @JsonProperty("total_elements") long totalElements) {
    /** Copia defensiva de los ítems. */
    public AuditPageResponse {
      items = List.copyOf(items);
    }
  }

  /* Proyección segura de auditoría con identificadores, acción, correlación y fecha. */
  public record AuditItem(
      @JsonProperty("event_id") UUID eventId,
      @JsonProperty("course_id") UUID courseId,
      @JsonProperty("challenge_id") UUID challengeId,
      @JsonProperty("calibration_run_id") UUID calibrationRunId,
      @JsonProperty("actor_id") UUID actorId,
      @JsonProperty("actor_role") String actorRole,
      @JsonProperty("action") String action,
      @JsonProperty("reason_code") String reasonCode,
      @JsonProperty("request_id") String requestId,
      @JsonProperty("traceparent") String traceparent,
      @JsonProperty("details") Map<String, String> details,
      @JsonProperty("occurred_at") Instant occurredAt) { }
}
