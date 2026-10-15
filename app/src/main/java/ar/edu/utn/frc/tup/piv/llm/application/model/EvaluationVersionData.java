package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

/** @param rubricVersionId rubric version identifier
 * @param rubricKind rubric type
 * @param provider provider name
 * @param modelVersionId model version
 * @param promptVersion prompt digest
 * @param policyVersion evaluation policy version */
public record EvaluationVersionData(
    UUID rubricVersionId,
    String rubricKind,
    String provider,
    String modelVersionId,
    String promptVersion,
    String policyVersion) { }
