package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationMetricsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationEffect;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluationStatusPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ChallengeAssignment;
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
  /** Efecto medido de la calibración, o {@code null}. */
  private CalibrationMetricsPort metrics;
  /** Reglas del docente congeladas con la calibración, o {@code null}. */
  private CourseEvaluatorRulesPort teacherRules;

  /** @param repositoryParam repositorio de estado de calibración/evaluación */
  public CourseEvaluationStatusService(CourseEvaluationStatusPort repositoryParam) {
    this.repository = repositoryParam;
  }

  /** @param metricsParam efecto medido de la calibración
   * @param rulesParam reglas del docente congeladas */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setRuleEffect(CalibrationMetricsPort metricsParam, CourseEvaluatorRulesPort rulesParam) {
    this.metrics = metricsParam;
    this.teacherRules = rulesParam;
  }

  /** Las reglas que entraron con la calibración vigente y no acercaron las
   * notas en los casos nuevos (SIN_EFECTO o ALEJA al excluir los casos de los
   * que nacieron). Es un aviso para el docente: la regla no se descarta sola.
   * @param courseId id del curso/cohorte
   * @return ids de esas reglas; vacío si no se pudo medir */
  public java.util.Set<UUID> rulesWithoutEffectOnNewCases(UUID courseId) {
    if (metrics == null || teacherRules == null) {
      return java.util.Set.of();
    }
    return repository.activeCalibration(courseId)
        .flatMap(active -> metrics.findNewCasesEffect(active.calibrationRunId())
            .filter(effect -> effect.verdict() != CalibrationEffect.Verdict.ACERCA)
            .map(effect -> teacherRules.newRuleIds(active.calibrationRunId(), courseId)))
        .orElse(java.util.Set.of());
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

  /**
   * La organización puede publicar otra guía base: la evaluación sigue con la
   * que se certificó y hay que recalibrar para que rija la nueva.
   * @param active calibración activa del curso
   * @return true si la guía base vigente de la organización difiere de la que
   *     congeló la calibración
   */
  public boolean baseGuideOutdated(ActiveCalibration active) {
    return skillsVersions != null
        && skillsVersions.isBaseGuideOutdated(active.calibrationRunId(), active.courseId());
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
}
