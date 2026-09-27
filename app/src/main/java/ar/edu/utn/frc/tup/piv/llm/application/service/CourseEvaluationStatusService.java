package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseEvaluationStatusRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ChallengeAssignment;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PendingEvaluation;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Estado de evaluación vigente del curso (calibración activa). */
@Service
@Transactional(readOnly = true)
public class CourseEvaluationStatusService {

  /** Repositorio de estado de calibración/evaluación por curso. */
  private final CourseEvaluationStatusRepository repository;

  /** @param repositoryParam repositorio de estado de calibración/evaluación */
  public CourseEvaluationStatusService(CourseEvaluationStatusRepository repositoryParam) {
    this.repository = repositoryParam;
  }

  /** @param courseId id del curso/cohorte
   * @return la calibración activa del curso, si tiene una */
  public Optional<ActiveCalibration> activeCalibration(UUID courseId) {
    return repository.activeCalibration(courseId);
  }

  /** @param courseId id del curso/cohorte
   * @return asignaciones calibración↔desafío vigentes en el curso */
  public List<ChallengeAssignment> assignments(UUID courseId) {
    return repository.assignments(courseId);
  }

  /** @param courseId id del curso/cohorte
   * @return evaluaciones pendientes de reanudar en el curso */
  public List<PendingEvaluation> pendingEvaluations(UUID courseId) {
    return repository.pendingEvaluations(courseId);
  }
}
