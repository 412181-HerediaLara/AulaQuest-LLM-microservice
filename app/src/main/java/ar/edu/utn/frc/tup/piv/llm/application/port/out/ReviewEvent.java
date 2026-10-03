package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.ReviewAction;
import java.time.Instant;
import java.util.UUID;

// Evento de auditoría para registrar una acción sobre un borrador o pregunta.
public record ReviewEvent(
    UUID id,
    UUID draftId,
    UUID questionId,
    UUID courseCohortId,
    UUID actorId,
    ReviewAction action,
    String beforeState,
    String afterState,
    String requestId,
    String traceparent,
    Instant createdAt) {
}
