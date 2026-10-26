package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/** DTOs para la verificación manual de calibración. */
public final class CalibrationVerificationDtos {

  /** Longitud máxima del motivo administrativo en caracteres. */
  public static final int MAX_REASON_LENGTH = 500;
  /** Nombre JSON del campo de cohorte de curso. */
  public static final String JSON_COURSE_COHORT_ID = "course_cohort_id";

  private CalibrationVerificationDtos() { }

  public record TriggerManualVerificationRequest(
      @NotBlank(message = "El motivo de verificación manual es obligatorio")
      @Size(max = MAX_REASON_LENGTH, message = "El motivo no puede exceder 500 caracteres")
      String reason
  ) {
    /** Valida invariantes defensivas. */
    public TriggerManualVerificationRequest {
      if (reason == null || reason.isBlank()) {
        throw new IllegalArgumentException("MANUAL_VERIFICATION_REASON_REQUIRED");
      }
      reason = reason.trim();
    }
  }

  public record VerificationSummaryResponse(
      @NotNull @JsonProperty("verification_id") UUID verificationId,
      @NotNull @JsonProperty(JSON_COURSE_COHORT_ID) UUID courseCohortId,
      @NotNull @JsonProperty("activation_id") UUID activationId,
      @JsonProperty("deployment_id") UUID deploymentId,
      @NotNull @JsonProperty("window_key") String windowKey,
      @NotNull String origin,
      String reason,
      @NotNull String state,
      @JsonProperty("attempt_count") int attemptCount,
      @JsonProperty("next_retry_at") OffsetDateTime nextRetryAt,
      @NotNull @JsonProperty("requested_at") OffsetDateTime requestedAt,
      @JsonProperty("started_at") OffsetDateTime startedAt,
      @JsonProperty("finished_at") OffsetDateTime finishedAt,
      @JsonProperty("last_error_code") String lastErrorCode
  ) { }

  public record VerificationDetailResponse(
      @NotNull @JsonProperty("verification_id") UUID verificationId,
      @NotNull @JsonProperty(JSON_COURSE_COHORT_ID) UUID courseCohortId,
      @NotNull @JsonProperty("activation_id") UUID activationId,
      @JsonProperty("deployment_id") UUID deploymentId,
      @NotNull @JsonProperty("window_key") String windowKey,
      @NotNull String origin,
      String reason,
      @NotNull String state,
      @JsonProperty("attempt_count") int attemptCount,
      @JsonProperty("next_retry_at") OffsetDateTime nextRetryAt,
      @NotNull @JsonProperty("requested_at") OffsetDateTime requestedAt,
      @JsonProperty("started_at") OffsetDateTime startedAt,
      @JsonProperty("finished_at") OffsetDateTime finishedAt,
      @JsonProperty("last_error_code") String lastErrorCode,
      @JsonProperty("calibration_validity") String calibrationValidity,
      @JsonProperty("evaluator_availability") String evaluatorAvailability,
      @JsonProperty("calibration_run_id") UUID calibrationRunId,
      @JsonProperty("provider_fingerprint") String providerFingerprint,
      @JsonProperty("observed_provider") String observedProvider,
      @JsonProperty("observed_model") String observedModel,
      @JsonProperty("observed_model_version") String observedModelVersion,
      @JsonProperty("metric_summary") Map<String, Object> metricSummary,
      @JsonProperty("safe_reason_code") String safeReasonCode,
      @JsonProperty("observed_at") OffsetDateTime observedAt
  ) { }

  public record ReactivateCalibrationRequest(
      @NotBlank(message = "El motivo de reactivación es obligatorio")
      @Size(max = MAX_REASON_LENGTH, message = "El motivo no puede exceder 500 caracteres")
      String reason
  ) {
    /** Valida invariantes defensivas. */
    public ReactivateCalibrationRequest {
      if (reason == null || reason.isBlank()) {
        throw new IllegalArgumentException("MANUAL_VERIFICATION_REASON_REQUIRED");
      }
      reason = reason.trim();
    }
  }

  public record CalibrationStatusResponse(
      boolean registered,
      @NotNull @JsonProperty("calibration_state") String calibrationState,
      @JsonProperty("effective_calibration_id") UUID effectiveCalibrationId,
      @JsonProperty("calibration_validity") String calibrationValidity,
      @JsonProperty("evaluator_availability") String evaluatorAvailability,
      @JsonProperty("effective_calibration_run_id") UUID effectiveCalibrationRunId,
      @JsonProperty("safe_reason_code") String safeReasonCode
  ) { }
}
