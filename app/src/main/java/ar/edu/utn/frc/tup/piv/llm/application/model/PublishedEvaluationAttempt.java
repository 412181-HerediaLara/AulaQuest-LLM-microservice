package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.Instant;
import java.util.UUID;

/** Published evaluation metadata needed when a learner submits an appeal.
 * @param id published evaluation identifier
 * @param learnerId learner identifier
 * @param courseCohortId owning course cohort
 * @param publishedAt publication time */
public record PublishedEvaluationAttempt(
    UUID id, UUID learnerId, UUID courseCohortId, Instant publishedAt) { }
