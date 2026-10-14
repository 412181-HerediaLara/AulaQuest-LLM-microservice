package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonProperty;

/** HTTP records for the required-resource projection. */
public final class RequiredResourceDtos {
  /** Minimum accepted snapshot and source version. */
  public static final long MIN_VERSION = 1L;

  private RequiredResourceDtos() { }

  /** Idempotent Courses snapshot.
   * @param syncBatchId batch identity
   * @param snapshotVersion monotonically increasing snapshot version
   * @param items registered resources
   */
  public record SyncRequest(
      @NotNull @JsonProperty("sync_batch_id") UUID syncBatchId,
      @Min(1) @JsonProperty("snapshot_version") long snapshotVersion,
      @NotEmpty @Valid List<Item> items) {
    /** Validates the snapshot version. */
    public SyncRequest {
      if (snapshotVersion < MIN_VERSION) {
        throw new IllegalArgumentException("snapshotVersion must be positive");
      }
    }
  }

  /** @param resourceType resource kind
   * @param resourceId external resource identity
   * @param courseCohortId course cohort identity
   * @param sourceActive source activity flag
   * @param requiresCalibration calibration requirement flag
   * @param sourceVersion source version */
  public record Item(
      @NotNull @JsonProperty("resource_type") RequiredResource.ResourceType resourceType,
      @NotNull @JsonProperty("resource_id") UUID resourceId,
      @NotNull @JsonProperty("course_cohort_id") UUID courseCohortId,
      @JsonProperty("source_active") boolean sourceActive,
      @JsonProperty("requires_calibration") boolean requiresCalibration,
      @Min(1) @JsonProperty("source_version") long sourceVersion) {
    /** Validates the source version. */
    public Item {
      if (sourceVersion < MIN_VERSION) {
        throw new IllegalArgumentException("sourceVersion must be positive");
      }
    }
  }

  /** Calibration status read model.
   * @param registered whether the resource is registered
   * @param calibrationState contract calibration state
   * @param effectiveCalibrationId effective calibration run id, when any
   */
  public record Status(boolean registered, String calibrationState, UUID effectiveCalibrationId) { }

  public record StatusResponse(
      boolean registered,
      @JsonProperty("calibration_state") String calibrationState,
      @JsonProperty("effective_calibration_id") UUID effectiveCalibrationId,
      @JsonProperty("calibration_validity") String calibrationValidity,
      @JsonProperty("evaluator_availability") String evaluatorAvailability) {
    /** Backward compatible constructor for the existing status adapter.
     * @param registeredParam course registration state
     * @param calibrationStateParam deprecated calibration state
     * @param effectiveCalibrationIdParam effective run id
     */
    public StatusResponse(boolean registeredParam, String calibrationStateParam,
        UUID effectiveCalibrationIdParam) {
      this(registeredParam, calibrationStateParam, effectiveCalibrationIdParam,
          validity(registeredParam, calibrationStateParam),
          availability(registeredParam, calibrationStateParam));
    }

    private static String validity(boolean registered, String state) {
      if (!registered) {
        return "NO_ACTIVE";
      }
      return switch (state) {
        case "ACTIVE" -> "VALID";
        case "RUNNING" -> "VERIFICATION_PENDING";
        case "FAILED", "RECALIBRATION_REQUIRED", "RECALIBRATION_REQUIRED_DEPLOYMENT_CHANGED" ->
            "RECALIBRATION_REQUIRED";
        case "BLOCKED_SECURITY" -> "SECURITY_SUSPENDED";
        default -> "NO_CALIBRATED_PROVIDER_UNAVAILABLE";
      };
    }

    private static String availability(boolean registered, String state) {
      return registered && ("ACTIVE".equals(state) || "RUNNING".equals(state))
          ? "AVAILABLE" : "UNAVAILABLE";
    }
  }

  /** Course-scoped grouped resources exposed by the HTTP boundary.
   * @param courseCohortId course cohort identity
   * @param courses registered course resources
   * @param challenges registered challenge resources
   */
  public record CourseResourcesResponse(
      @JsonProperty("course_cohort_id") UUID courseCohortId,
      List<ResourceResponse> courses,
      List<ResourceResponse> challenges) { }

  /** Public resource row; application read models remain behind the adapter.
   * @param resourceId resource identity
   * @param calibrationState effective calibration state
   */
  public record ResourceResponse(
      @JsonProperty("resource_id") UUID resourceId,
      @JsonProperty("calibration_state") String calibrationState) { }
}
