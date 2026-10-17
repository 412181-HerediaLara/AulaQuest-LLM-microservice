package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotEmpty;
import java.time.Instant;
import java.util.UUID;

/** Immutable HTTP records for the calibration profile contract. */
public final class CalibrationProfileDtos {
  private CalibrationProfileDtos() { }

  /** @param id operation identifier
   * @param state operation state
   * @param createdAt creation timestamp
   * @return lifecycle receipt for an accepted operation */
  public static OperationResponse operation(UUID id, String state, Instant createdAt) {
    return new OperationResponse(id, state, createdAt, java.util.List.of(), java.util.List.of());
  }

  /** Public calibration registration and availability state.
   * @param registered whether a calibration is registered
   * @param calibrationState deprecated historical state
   * @param calibrationValidity validity of the calibration
   * @param evaluatorAvailability availability of the evaluator
   * @param effectiveCalibrationRunId active immutable run
   */
  public record StatusResponse(
      boolean registered,
      @JsonProperty("calibration_state") String calibrationState,
      @JsonProperty("calibration_validity") String calibrationValidity,
      @JsonProperty("evaluator_availability") String evaluatorAvailability,
      @JsonProperty("effective_calibration_run_id") UUID effectiveCalibrationRunId) { }

  /** Aggregate deferred evaluation counters without student details.
   * @param pendingCount pending evaluation count
   * @param exhaustedCount exhausted evaluation count
   * @param oldestPendingAt oldest pending timestamp
   * @param updatedAt summary timestamp
   */
  public record DeferredSummaryResponse(
      @JsonProperty("pending_count") long pendingCount,
      @JsonProperty("retry_exhausted_count") long exhaustedCount,
      @JsonProperty("oldest_pending_at") Instant oldestPendingAt,
      @JsonProperty("updated_at") Instant updatedAt) { }

  /** Minimal workflow operation receipt.
   * @param id operation identifier
   * @param state current operation state
   * @param createdAt creation timestamp
   * @param migrableChallenges challenges eligible for migration
   * @param lockedChallenges challenges blocked from migration
   */
  public record OperationResponse(
      UUID id, String state, @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("migrable_challenges") java.util.List<UUID> migrableChallenges,
      @JsonProperty("locked_challenges") java.util.List<UUID> lockedChallenges) { }

  /** @param id run ID
   * @param previewToken confirmation
   * @param createdAt creation
   * @param expiresAt expiry
   * @param migrableChallenges eligible IDs
   * @param lockedChallenges blocked IDs */
  public record CalibrationActivationPreviewResponse(
      UUID id, @JsonProperty("preview_token") String previewToken,
      @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("expires_at") Instant expiresAt,
      @JsonProperty("migrable_challenges") java.util.List<UUID> migrableChallenges,
      @JsonProperty("locked_challenges") java.util.List<UUID> lockedChallenges) { }

  /** Activation command referencing an immutable calibration run.
   * @param calibrationRunId immutable calibration run identifier
   * @param previewToken confirmation token from the preview
   * @param challengeIds selected challenges to migrate
   */
  public record ActivationInput(
      @NotNull @JsonProperty("calibration_run_id") UUID calibrationRunId,
      @NotBlank @JsonProperty("preview_token") String previewToken,
      @NotNull @NotEmpty @JsonProperty("challenge_ids") java.util.Set<UUID> challengeIds) { }
}
