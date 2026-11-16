package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Sesión del copiloto de calibración de un docente en un curso (y, opcionalmente, un desafío).
 * {@code bundleDraft} es el bundle v2 a medio armar; {@code draftMeta} guarda lo que el copiloto
 * necesita y no es parte del bundle. {@code revision} sube con cada cambio aplicado y sirve de
 * bloqueo optimista.
 *
 * @param id identificador
 * @param organizationId organización dueña
 * @param courseCohortId curso-cohorte, clave de partición
 * @param challengeId desafío, o {@code null} si la sesión es del curso
 * @param ownerUserId docente dueño
 * @param stage etapa actual
 * @param bundleDraft bundle v2 parcial
 * @param draftMeta metadatos del copiloto fuera del bundle
 * @param revision versión para bloqueo optimista
 * @param turnCount mensajes con modelo consumidos
 * @param createdAt alta
 * @param updatedAt último cambio
 * @param expiresAt vencimiento
 */
public record CopilotSession(
    UUID id,
    UUID organizationId,
    UUID courseCohortId,
    UUID challengeId,
    UUID ownerUserId,
    CopilotStage stage,
    JsonNode bundleDraft,
    JsonNode draftMeta,
    long revision,
    int turnCount,
    Instant createdAt,
    Instant updatedAt,
    Instant expiresAt) {

  /** Valida los invariantes de la sesión. */
  public CopilotSession {
    Objects.requireNonNull(id, "id es obligatorio");
    Objects.requireNonNull(organizationId, "organizationId es obligatorio y no puede ser nulo");
    Objects.requireNonNull(courseCohortId, "courseCohortId es obligatorio");
    Objects.requireNonNull(ownerUserId, "ownerUserId es obligatorio");
    Objects.requireNonNull(stage, "stage es obligatoria");
    Objects.requireNonNull(bundleDraft, "bundleDraft es obligatorio");
    Objects.requireNonNull(draftMeta, "draftMeta es obligatorio");
    Objects.requireNonNull(expiresAt, "expiresAt es obligatorio");
    if (revision < 0) {
      throw new IllegalArgumentException("revision no puede ser negativa");
    }
    if (turnCount < 0) {
      throw new IllegalArgumentException("turnCount no puede ser negativo");
    }
  }

  /** @return {@code true} si la sesión sigue en curso (no terminó ni se descartó) */
  public boolean isActive() {
    return !stage.isTerminal();
  }

  /** @param now instante de referencia
   * @return {@code true} si ya venció */
  public boolean isExpired(Instant now) {
    return now.isAfter(expiresAt);
  }
}
