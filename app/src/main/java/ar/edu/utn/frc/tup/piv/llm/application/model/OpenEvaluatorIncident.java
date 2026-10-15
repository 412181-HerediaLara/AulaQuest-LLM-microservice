package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.Instant;
import java.util.UUID;

/** Evaluator-down incident as seen by the application layer.
 * @param id incident identifier
 * @param deploymentId affected deployment, or null
 * @param reasonCode blind reason of the outage
 * @param openedAt opening moment
 */
public record OpenEvaluatorIncident(
    UUID id, UUID deploymentId, String reasonCode, Instant openedAt) { }
