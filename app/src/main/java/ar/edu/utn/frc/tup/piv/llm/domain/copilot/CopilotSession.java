package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

// Sesión del copiloto de calibración de un docente en un curso (y,
// opcionalmente, un desafío). bundleDraft es el bundle v2 a medio armar;
// draftMeta guarda lo que el copiloto necesita fuera del bundle; revision sube
// con cada cambio aplicado (bloqueo optimista). Componentes: id,
// organizationId, courseCohortId, challengeId (null si es de curso),
// ownerUserId, stage, bundleDraft, draftMeta, revision, turnCount (mensajes con
// modelo consumidos), createdAt, updatedAt, expiresAt.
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

  /**
   * @param now instante de referencia
   * @return {@code true} si ya venció
   */
  public boolean isExpired(Instant now) {
    return now.isAfter(expiresAt);
  }

  /** @return desafío que calibra el borrador, o nulo si es del curso */
  public UUID scopedChallengeId() {
    JsonNode scoped = bundleDraft.path("challenge_id");
    return "CHALLENGE".equals(bundleDraft.path("kind").asText(null)) && scoped.isTextual()
        ? UUID.fromString(scoped.asText()) : null;
  }
}
