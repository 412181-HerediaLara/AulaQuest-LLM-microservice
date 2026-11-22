package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationEvaluatorSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.baseguide.BaseGuideService;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion.Skill;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Versión del conjunto de skills con la que corre una calibración modular: la
 * registra al empezar y permite saber si el curso la cambió desde entonces. */
@Service
public class CalibrationSkillsVersions {
  /** Catálogo de skills y versión registrada por corrida. */
  private final CalibrationEvaluatorSkillsPort skills;

  /** Teacher rules recorded with the governing calibration, if available. */
  private final CourseEvaluatorRulesPort teacherRules;

  /** Guía base que congeló cada calibración; nulo si no está disponible. */
  private BaseGuideService baseGuides;

  /** @param skillsParam catálogo de skills y versión registrada por corrida */
  public CalibrationSkillsVersions(CalibrationEvaluatorSkillsPort skillsParam) {
    this.skills = skillsParam;
    this.teacherRules = null;
  }

  /** @param skillsParam skill catalog
   * @param rulesParam teacher rules snapshot reader */
  @org.springframework.beans.factory.annotation.Autowired
  public CalibrationSkillsVersions(CalibrationEvaluatorSkillsPort skillsParam, CourseEvaluatorRulesPort rulesParam) {
    this.skills = skillsParam;
    this.teacherRules = rulesParam;
  }

  /** @param guidesParam guía base congelada con cada calibración */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setBaseGuides(BaseGuideService guidesParam) {
    this.baseGuides = guidesParam;
  }

  /**
   * Indica si la guía base cambió desde la calibración que rige al curso.
   * @param runId calibración a consultar
   * @param courseId curso de la calibración
   * @return true si rige al curso y la guía vigente es otra
   */
  public boolean isBaseGuideOutdated(UUID runId, UUID courseId) {
    return baseGuides != null && baseGuides.isGoverningOutdated(runId, courseId);
  }

  /** Lee las skills activas del curso y registra su versión en la corrida.
   * @param runId corrida que empieza
   * @param courseId curso de la corrida
   * @return las skills activas del curso en este momento */
  public List<CalibrationEvaluatorSkill> beginRun(UUID runId, UUID courseId) {
    List<CalibrationEvaluatorSkill> active = skills.findActiveCalibrationSkills(courseId);
    skills.saveCalibrationSkillsVersion(runId, versionOf(active).hash());
    return active;
  }

  /** Toma el lock de las skills del curso hasta el fin de la transacción: un
   * cambio de skills simultáneo espera, o termina antes y queda a la vista.
   * @param courseId curso de la corrida */
  public void lockCourse(UUID courseId) {
    skills.lockCalibrationSkills(courseId);
  }

  /** Alinea los adjuntos del curso con la foto de la corrida que se activa: la
   * calibración vigente es la verdad sobre qué skills evalúan.
   * @param courseId curso de la corrida
   * @param runId corrida activada */
  public void alignToRun(UUID courseId, UUID runId) {
    skills.alignCourseSkills(courseId, runId);
  }

  /** Indica si el curso cambió sus skills desde que empezó la corrida. Una
   * corrida sin versión registrada nunca figura como desactualizada.
   * @param runId corrida a consultar
   * @param courseId curso de la corrida
   * @return true si la versión registrada difiere de la actual */
  public boolean isOutdated(UUID runId, UUID courseId) {
    return skills
        .findCalibrationSkillsVersion(runId)
        .map(recorded -> !recorded.equals(versionOf(skills.findActiveCalibrationSkills(courseId)).hash()))
        .orElse(false) || baseGuides != null && baseGuides.isOutdated(runId);
  }

  /** Indica si la calibración vigente del curso quedó detrás de sus skills: la
   * evaluación sigue con la foto de la corrida y las skills activas ya son otras.
   * @param runId corrida a consultar
   * @param courseId curso de la corrida
   * @return true si hay que recalibrar para que rijan las skills actuales */
  public boolean isGoverningOutdated(UUID runId, UUID courseId) {
    return skills.isGoverningSkillsOutdated(courseId, runId)
        || teacherRules != null && teacherRules.isGoverningOutdated(runId, courseId)
        || isBaseGuideOutdated(runId, courseId);
  }

  private static EvaluatorSkillSetVersion versionOf(List<CalibrationEvaluatorSkill> active) {
    return EvaluatorSkillSetVersion.of(
        active.stream().map(s -> new Skill(s.skillKey(), s.systemInstruction())).toList());
  }
}
