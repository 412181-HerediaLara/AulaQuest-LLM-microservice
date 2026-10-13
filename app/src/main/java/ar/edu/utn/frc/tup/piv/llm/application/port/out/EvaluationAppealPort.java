package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.AppealPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.AppealStatus;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationAppeal;
import java.util.Optional;
import java.util.UUID;

/** Persistencia append-only de las apelaciones sobre evaluaciones publicadas. */
public interface EvaluationAppealPort {
  /** @param appeal apelación a registrar
   * @return la apelación, o vacío si la evaluación ya tenía una */
  Optional<EvaluationAppeal> insert(EvaluationAppeal appeal);

  /** @param evaluationId evaluación apelada
   * @return su apelación, si existe */
  Optional<EvaluationAppeal> findByEvaluation(UUID evaluationId);

  /** @param courseId cohorte del curso
   * @param status estado pedido, o {@code null} para todos
   * @param page número de página, desde 0
   * @param size tamaño de página
   * @return la página, de la más reciente a la más antigua */
  AppealPage list(UUID courseId, AppealStatus status, int page, int size);
}
