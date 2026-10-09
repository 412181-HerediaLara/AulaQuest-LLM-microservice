package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationDetail;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.TeacherEvaluationState;
import java.util.Optional;
import java.util.UUID;

/** Lectura docente de evaluaciones publicadas y diferidas de un curso. */
public interface TeacherEvaluationQueryPort {
  /** @param courseId cohorte del curso
   * @param criteria estado y rango de puntaje pedidos
   * @param page número de página, desde 0
   * @param size tamaño de página
   * @return la página, de la más reciente a la más antigua */
  TeacherEvaluationPage list(UUID courseId, Criteria criteria, int page, int size);

  /** @param courseId cohorte del curso
   * @param attemptId intento consultado
   * @param page página de la transcripción, desde 0
   * @param size tamaño de página de la transcripción
   * @return el detalle, o vacío si no existe o es de otro curso */
  Optional<TeacherEvaluationDetail> detail(
      UUID courseId, UUID attemptId, int page, int size);

  /** @param state estado pedido, o {@code null} para todos
   * @param minScore puntaje mínimo, o {@code null}
   * @param maxScore puntaje máximo, o {@code null} */
  record Criteria(TeacherEvaluationState state, Integer minScore, Integer maxScore) { }
}
