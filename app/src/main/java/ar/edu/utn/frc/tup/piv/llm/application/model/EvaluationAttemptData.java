package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

/** Intento y cohorte asociados a una evaluación publicada.
 * @param attemptId evaluated attempt
 * @param courseCohortId owning course cohort
 * @param learnerId learner identifier
 * @param evaluatedContentHash stable transcript digest */
public record EvaluationAttemptData(
    UUID attemptId, UUID courseCohortId, UUID learnerId, String evaluatedContentHash) { }
