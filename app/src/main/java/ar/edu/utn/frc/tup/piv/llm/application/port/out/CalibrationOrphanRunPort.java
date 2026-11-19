package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Corridas de calibración en ejecución que nadie lleva. */
public interface CalibrationOrphanRunPort {
  /** @param startedBefore instante anterior al cual una corrida en ejecución
   *     se da por abandonada
   * @param limit máximo de corridas a devolver
   * @return las corridas abandonadas, de la más vieja a la más nueva */
  List<Orphan> findRunningStartedBefore(Instant startedBefore, int limit);

  /** @param runId corrida abandonada
   * @param courseId curso de la corrida; nulo en una corrida de plataforma */
  record Orphan(UUID runId, UUID courseId) { }
}
