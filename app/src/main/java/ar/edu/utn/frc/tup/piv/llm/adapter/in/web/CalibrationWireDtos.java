package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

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

}
