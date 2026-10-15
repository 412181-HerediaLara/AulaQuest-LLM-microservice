package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.time.Instant;
import java.util.UUID;

/**
 * @param identity invocation and course identity
 * @param target evaluation or calibration target
 * @param profile profile snapshot and deployment details
 * @param hashes request and response hashes
 * @param validation validation outcome and code
 * @param trace invocation time and correlation context
 */
public record ModelInvocationEvidence(
    Identity identity,
    InvocationTarget target,
    Profile profile,
    Hashes hashes,
    Validation validation,
    Trace trace) {
  /** Gateway invocation and course/cohort partition.
   * @param invocationId gateway invocation ID
   * @param courseId course/cohort ID
   */
  public record Identity(UUID invocationId, UUID courseId) { }

  /** Exactly one business aggregate is associated with an invocation.
   * @param evaluationId evaluation identifier, when applicable
   * @param calibrationRunId calibration run identifier, when applicable
   */
  public record InvocationTarget(UUID evaluationId, UUID calibrationRunId) { }

  /** Existing immutable profile snapshot used by the invocation.
   * @param snapshotId V71 profile snapshot identifier
   * @param hash lowercase SHA-256 profile hash
   * @param schemaVersion structured output schema version
   * @param deploymentId model deployment identifier
   */
  public record Profile(UUID snapshotId, String hash, String schemaVersion, String deploymentId) { }

  /** Hashes only; request and response content are never included.
   * @param requestHash SHA-256 request hash
   * @param responseHash SHA-256 response hash
   */
  public record Hashes(String requestHash, String responseHash) { }

  /** Result of strict structured response validation.
   * @param status validation outcome
   * @param failureCode stable failure code, when rejected
   */
  public record Validation(String status, String failureCode) { }

  /** Invocation time and request tracing context.
   * @param occurredAt invocation timestamp
   * @param requestId request correlation ID
   * @param traceparent W3C trace context
   */
  public record Trace(Instant occurredAt, String requestId, String traceparent) { }
}
