package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Lookup and temporal versioning of course-specific or global calibration limits. */
public interface CalibrationLimitPolicyPort {
  /** @param courseId course/cohort scope; null requests the global policy
   * @param at instant at which the policy must be effective
   * @return the most specific effective policy, if configured
   */
  Optional<LimitPolicy> findEffective(UUID courseId, Instant at);

  /** Closes the current policy and inserts a new immutable value version.
   * @param policy version to create; effectiveTo must be null
   * @param changedByUserId administrative actor
   * @param reason auditable reason
   * @return persisted policy version
   */
  LimitPolicy saveVersion(LimitPolicy policy, UUID changedByUserId, String reason);

  /** Temporally versioned calibration policy.
   * @param policyId policy row identifier
   * @param courseId optional course scope; null means global
   * @param limits configured calibration limits
   * @param effectiveFrom start of policy validity
   * @param effectiveTo end of validity, or null while current
   */
  record LimitPolicy(
      UUID policyId,
      UUID courseId,
      Limits limits,
      Instant effectiveFrom,
      Instant effectiveTo) {

    /** Validates policy identity, temporal range, and configured limits. */
    public LimitPolicy {
      if (effectiveFrom == null) {
        throw CatalogCodes.unprocessable(
            "Calibration limit policy identity or validity is invalid",
            "effective_from", CatalogCodes.VALIDATION_REQUIRED, Map.of());
      }
      if (policyId == null || limits == null
          || (effectiveTo != null && !effectiveTo.isAfter(effectiveFrom))) {
        throw new IllegalArgumentException("Calibration limit policy identity or validity is invalid");
      }
    }

    /** @return maximum selected skill count */
    public Integer maxSkillCount() {
      return limits.maxSkillCount();
    }

    /** @return maximum aggregate skill bytes */
    public Long maxSkillBytes() {
      return limits.maxSkillBytes();
    }

    /** @return institutional context token limit */
    public Long maxContextTokens() {
      return limits.maxContextTokens();
    }

    /** @return maximum requests per window */
    public Integer maxRequestsPerWindow() {
      return limits.maxRequestsPerWindow();
    }

    /** @return request window duration in seconds */
    public Integer windowSeconds() {
      return limits.windowSeconds();
    }
  }

  /** Optional institutional limits; null means a limit is not configured.
   * @param maxSkillCount maximum selected skill count
   * @param maxSkillBytes maximum aggregate skill bytes
   * @param maxContextTokens institutional context token cap
   * @param maxRequestsPerWindow maximum requests in one window
   * @param windowSeconds request window duration
   */
  record Limits(
      Integer maxSkillCount,
      Long maxSkillBytes,
      Long maxContextTokens,
      Integer maxRequestsPerWindow,
      Integer windowSeconds) {

    /** Validates all configured limit values. */
    public Limits {
      requireNonNegative(maxSkillCount, "maxSkillCount");
      requireNonNegative(maxSkillBytes, "maxSkillBytes");
      requireNonNegative(maxContextTokens, "maxContextTokens");
      requireNonNegative(maxRequestsPerWindow, "maxRequestsPerWindow");
      if (windowSeconds != null && windowSeconds < 1) {
        throw CatalogCodes.unprocessable(
            "windowSeconds must be positive",
            "limits.window_seconds", CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 1));
      }
    }

    /** @param value nullable limit value
     * @param field field name for validation feedback
     */
    private static void requireNonNegative(Number value, String field) {
      if (value != null && value.longValue() < 0) {
        throw CatalogCodes.unprocessable(
            field + " must be non-negative",
            "limits." + field.replaceAll("([A-Z])", "_$1").toLowerCase(Locale.ROOT),
            CatalogCodes.VALIDATION_OUT_OF_RANGE,
            Map.of("min", 0));
      }
    }
  }
}
