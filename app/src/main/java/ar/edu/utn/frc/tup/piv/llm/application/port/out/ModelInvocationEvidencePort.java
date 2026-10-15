package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ModelInvocationEvidence;

/** Persistence boundary for redacted, hash-only model invocation evidence. */
public interface ModelInvocationEvidencePort {
  /** Persist evidence without raw prompt or response content.
   * @param evidence immutable invocation evidence
   */
  void save(ModelInvocationEvidence evidence);
}
