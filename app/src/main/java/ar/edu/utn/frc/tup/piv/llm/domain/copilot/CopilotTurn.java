package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

// Turno de la conversación de una sesión: mensaje o edición del docente, o
// respuesta del copiloto. El número de turno lo asigna la persistencia al
// guardarlo; al crear uno nuevo se pasa 0. Componentes: id, sessionId,
// organizationId, courseCohortId, turnNo, author, kind, text (o null), patch (o
// null), quickOptions (o null), focus (o null), status, errorCode (o null),
// phase (o null), progress (o null), stageSuggestion (o null), jobId (o null),
// idempotencyKey (o null), createdAt y updatedAt.
public record CopilotTurn(
    UUID id,
    UUID sessionId,
    UUID organizationId,
    UUID courseCohortId,
    int turnNo,
    CopilotAuthor author,
    CopilotTurnKind kind,
    String text,
    JsonNode patch,
    JsonNode quickOptions,
    String focus,
    CopilotTurnStatus status,
    String errorCode,
    String phase,
    JsonNode progress,
    String stageSuggestion,
    UUID jobId,
    String idempotencyKey,
    Instant createdAt,
    Instant updatedAt) {

  /** Valida los invariantes del turno. */
  public CopilotTurn {
    Objects.requireNonNull(id, "id es obligatorio");
    Objects.requireNonNull(sessionId, "sessionId es obligatorio");
    Objects.requireNonNull(organizationId, "organizationId es obligatorio y no puede ser nulo");
    Objects.requireNonNull(courseCohortId, "courseCohortId es obligatorio");
    Objects.requireNonNull(author, "author es obligatorio");
    Objects.requireNonNull(kind, "kind es obligatorio");
    Objects.requireNonNull(status, "status es obligatorio");
    if (turnNo < 0) {
      throw new IllegalArgumentException("turnNo no puede ser negativo");
    }
  }

  /**
   * Copia del turno con el trabajo que lo atiende.
   *
   * @param job trabajo encolado del turno
   * @return el mismo turno con {@code jobId} igual a {@code job}
   */
  public CopilotTurn withJobId(UUID job) {
    return new CopilotTurn(id, sessionId, organizationId, courseCohortId, turnNo, author, kind, text, patch,
        quickOptions, focus, status, errorCode, phase, progress, stageSuggestion, job, idempotencyKey, createdAt,
        updatedAt);
  }
}
