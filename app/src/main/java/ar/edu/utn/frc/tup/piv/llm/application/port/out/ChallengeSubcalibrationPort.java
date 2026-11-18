package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Corridas propias de un desafío y qué calibración lo gobierna (D-07 a D-09). */
public interface ChallengeSubcalibrationPort {
  /** @param courseId curso
   * @return la calibración activa y aprobada del curso, si hay */
  Optional<UUID> activeCourseRun(UUID courseId);

  /** @return el candidato global elegido para calibrar, si hay */
  Optional<UUID> calibrationTarget();

  /** Marca la corrida (y las de su grupo de estabilidad) como del desafío.
   * @param runId corrida encolada */
  void markChallengeScope(UUID runId);

  /** @param courseId curso
   * @param challengeId desafío
   * @param overlayId borrador del desafío que se calibra
   * @param runId corrida encolada
   * @param actorId docente que la lanzó */
  void recordRun(UUID courseId, UUID challengeId, UUID overlayId, UUID runId, UUID actorId);

  /** @param runId corrida de calibración
   * @return el desafío al que pertenece, si es una corrida propia de un desafío */
  Optional<UUID> challengeOfRun(UUID runId);

  /** Deja la corrida propia registrada como aprobada, sin hacerla regir.
   * @param runId corrida propia aprobada */
  void markPassed(UUID runId);

  /** @param courseId curso
   * @param challengeId desafío
   * @param runId corrida
   * @return estado de la corrida, si es una corrida propia de ese desafío */
  Optional<String> runState(UUID courseId, UUID challengeId, UUID runId);

  /** @param courseId curso
   * @param challengeId desafío
   * @return la corrida propia activa del desafío, si tiene */
  Optional<UUID> activeRun(UUID courseId, UUID challengeId);

  /** @param courseId curso
   * @param challengeId desafío
   * @return la corrida que hoy gobierna al desafío, si tiene asignación */
  Optional<UUID> governingRun(UUID courseId, UUID challengeId);

  /** Hace que la corrida gobierne al desafío, salvo que ya tenga intentos
   * calificados con la anterior (D-11).
   * @param courseId curso
   * @param challengeId desafío
   * @param runId corrida que pasa a regir
   * @return {@code false} si la asignación está bloqueada */
  boolean govern(UUID courseId, UUID challengeId, UUID runId);

  /** @param courseId curso
   * @param challengeId desafío
   * @param runId corrida propia activa, o {@code null} para volver a heredar */
  void activeSlot(UUID courseId, UUID challengeId, UUID runId);

  /** @param courseId curso
   * @param challengeId desafío
   * @return si la asignación del desafío está congelada: tuvo un intento
   *     calificado y una calibración nueva no lo reemplaza */
  boolean isFrozen(UUID courseId, UUID challengeId);
}
