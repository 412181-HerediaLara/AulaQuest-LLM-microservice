package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluationStatusPort;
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
  private final CourseEvaluationStatusPort repository;

  /** Detecta skills cambiadas, o {@code null}. */
  private CalibrationSkillsVersions skillsVersions;

  /** @param repositoryParam repositorio de estado de calibración/evaluación */
  public CourseEvaluationStatusService(CourseEvaluationStatusPort repositoryParam) {
    this.repository = repositoryParam;
  }

  /** @param skillsVersionsParam detecta si las skills del curso cambiaron */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setSkillsVersions(CalibrationSkillsVersions skillsVersionsParam) {
    this.skillsVersions = skillsVersionsParam;
  }

  /** La evaluación sigue con la foto de skills de la calibración activa; si las
   * skills del curso ya son otras, hay que recalibrar para que rijan.
   * @param active calibración activa del curso
   * @return true si las skills actuales difieren de las de la calibración */
  public boolean skillsOutdated(ActiveCalibration active) {
    return skillsVersions != null
        && skillsVersions.isGoverningOutdated(active.calibrationRunId(), active.courseId());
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
