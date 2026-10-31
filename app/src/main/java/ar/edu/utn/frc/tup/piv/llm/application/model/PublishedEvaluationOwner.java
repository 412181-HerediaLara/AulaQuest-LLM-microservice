package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

/** Owner of a published evaluation, read before the learner acts on it.
 * @param learnerId evaluated learner
 * @param organizationId organization of the row; {@code null} on old rows */
public record PublishedEvaluationOwner(UUID learnerId, UUID organizationId) { }
