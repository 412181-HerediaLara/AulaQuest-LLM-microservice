package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.Instant;
import java.util.UUID;

/** Intento estacionado en la cola diferida, a la espera de algo externo.
 * @param attemptId intento
 * @param courseCohortId curso del intento
 * @param challengeId desafío, o nulo
 * @param organizationId organización dueña de la fila
 * @param since desde cuándo espera */
public record ParkedAttempt(
    UUID attemptId, UUID courseCohortId, UUID challengeId, UUID organizationId, Instant since) { }
