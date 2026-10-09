package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistencia append-only de las correcciones docentes de una evaluación. */
public interface EvaluationCorrectionPort {
  /** Toma el candado de la evaluación hasta el fin de la transacción, para que dos
   * correcciones concurrentes se encadenen en orden.
   * @param evaluationId evaluación a corregir */
  void lock(UUID evaluationId);

  /** @param correction corrección a registrar
   * @return la corrección guardada, o vacío si la apelación ya estaba resuelta */
  Optional<EvaluationCorrection> insert(EvaluationCorrection correction);

  /** @param evaluationId evaluación corregida
   * @return su última corrección, si tiene */
  Optional<EvaluationCorrection> findLatest(UUID evaluationId);

  /** @param evaluationId evaluación corregida
   * @return sus correcciones, de la más antigua a la más reciente */
  List<EvaluationCorrection> findAll(UUID evaluationId);

  /** @param evaluationId evaluación consultada
   * @return la nota de la última corrección CORRECTED, si hay */
  Optional<Integer> findCurrentScore(UUID evaluationId);
}
