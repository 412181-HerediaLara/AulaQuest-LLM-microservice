package ar.edu.utn.frc.tup.piv.llm.application.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

/** @param attemptId attempt id
 * @param courseCohortId partition key
 * @param learnerId learner id
 * @param challengeId challenge, or null
 * @param transcript transcript, or null
 * @param incidentId incident, or null */
public record DeferredRetryAttempt(
    UUID attemptId,
    UUID courseCohortId,
    UUID learnerId,
    UUID challengeId,
    JsonNode transcript,
    UUID incidentId) { }
