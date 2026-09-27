package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import java.time.OffsetDateTime;
import java.util.UUID;

/** Asignación de la calibración vigente de un desafío.
 * @param challengeId desafío asignado
 * @param calibrationRunId corrida de calibración asignada al desafío
 * @param lockedAt momento en que se bloqueó la asignación */
public record ChallengeAssignment(
    UUID challengeId, UUID calibrationRunId, OffsetDateTime lockedAt) {
  /** @return {@code true} si la asignación está bloqueada (no puede */
  public boolean locked() {
    return lockedAt != null;
  }
}
