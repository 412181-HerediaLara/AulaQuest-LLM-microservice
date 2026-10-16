package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationProfileSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationEvidencePort;
import org.springframework.stereotype.Component;

/** Groups persistence ports needed for WP10-B evaluation evidence.
 * @param profileSnapshots immutable rubric profile persistence
 * @param invocationEvidence privacy-safe invocation evidence storage */
@Component
public record EvaluationEvidencePorts(
    EvaluationProfileSnapshotPort profileSnapshots,
    ModelInvocationEvidencePort invocationEvidence) { }
