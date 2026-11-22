package ar.edu.utn.frc.tup.piv.llm.application.port.in;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CompiledEffectiveEvaluationProfile;
import java.util.UUID;

/** Compiles and snapshots an exact effective evaluation profile. */
public interface CompileEffectiveProfileUseCase {
  /** @param command compilation inputs and tracing context
   * @return compiled profile and persisted snapshot id */
  CompiledProfileResult compile(CompileEffectiveProfileCommand command);

  /** Compiles like {@link #compile} but persists nothing: for rehearsals.
   * @param command compilation inputs and tracing context
   * @return the canonical compiled profile */
  CompiledEffectiveEvaluationProfile preview(CompileEffectiveProfileCommand command);

  /** Inputs required to compile an effective profile.
   * @param scope course, challenge and deployment selection
   * @param versions schema, compiler, policy and output schema versions
   * @param canonicalProfileJson effective profile content
   * @param trace request correlation identifiers
   */
  record CompileEffectiveProfileCommand(ProfileScope scope, ProfileVersions versions,
      String canonicalProfileJson, RequestTrace trace) { }

  /** Course, challenge and deployment scope of the profile.
   * @param courseId course/cohort partition
   * @param challengeId optional challenge scope
   * @param deploymentId selected model deployment
   */
  record ProfileScope(UUID courseId, UUID challengeId, String deploymentId) { }

  /** Compiler and output contract versions.
   * @param schemaVersion effective profile schema version
   * @param compilerVersion profile compiler version
   * @param policyVersion evaluation policy version
   * @param outputSchemaVersion output schema version
   */
  record ProfileVersions(String schemaVersion, String compilerVersion, String policyVersion,
      String outputSchemaVersion) { }

  /** Trace context persisted through the snapshot port.
   * @param requestId request correlation identifier
   * @param traceparent W3C trace context
   */
  record RequestTrace(String requestId, String traceparent) { }

  /** Result is returned only after snapshot persistence.
   * @param profile immutable compiled profile
   * @param snapshotId persisted profile snapshot identifier
   */
  record CompiledProfileResult(CompiledEffectiveEvaluationProfile profile, UUID snapshotId) { }
}
