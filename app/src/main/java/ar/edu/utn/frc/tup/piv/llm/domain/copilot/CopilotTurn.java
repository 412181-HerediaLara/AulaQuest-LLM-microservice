package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Turno de la conversación de una sesión: un mensaje o edición del docente, o una respuesta del
 * copiloto. El número de turno lo asigna la persistencia al guardarlo; al crear un turno nuevo
 * se pasa {@code 0}.
 *
 * @param id identificador
 * @param sessionId sesión a la que pertenece
 * @param organizationId organización dueña
 * @param courseCohortId curso-cohorte
 * @param turnNo número dentro de la sesión (asignado por la persistencia)
 * @param author quién lo produjo
 * @param kind qué hizo
 * @param text texto del mensaje, o {@code null}
 * @param patch operaciones aplicadas, o {@code null}
 * @param quickOptions opciones rápidas del copiloto, o {@code null}
 * @param focus ruta del elemento que se pidió cambiar, o {@code null}
 * @param status estado
 * @param errorCode código de error si falló, o {@code null}
 * @param phase fase en curso (código), o {@code null}
 * @param progress {@code {current,total}} mientras corre, o {@code null}
 * @param stageSuggestion etapa que el copiloto sugiere, o {@code null}
 * @param jobId trabajo de la cola que lo ejecuta, o {@code null}
 * @param idempotencyKey clave de idempotencia del docente, o {@code null}
 * @param createdAt alta
 * @param updatedAt último cambio
 */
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
}
