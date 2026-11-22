package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.List;
import java.util.UUID;

// Cambió el segundo evaluador o el árbitro de un curso con calibración vigente:
// el equipo que la certificó ya no es el que corrige y conviene recalibrar. La
// calibración sigue vigente.
/** Payload de {@code CALIBRATION_TEAM_CHANGED} v1; solo avisa.
 * @param courseId curso-cohorte con la calibración vigente
 * @param function {@code EVALUATOR_B} o {@code EVALUATOR_ARBITER}
 * @param challengeIds desafíos del curso con calibración asignada
 * @param teacherIds docentes que calibraron esos desafíos: quien los recibe
 *     avisa a cada uno además del titular del curso */
public record CalibrationTeamChangedEvent(
    UUID courseId, String function, List<UUID> challengeIds, List<UUID> teacherIds) {
  /** Copia defensiva. */
  public CalibrationTeamChangedEvent {
    challengeIds = List.copyOf(challengeIds);
    teacherIds = List.copyOf(teacherIds);
  }
}
