package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorCourseSkillsPort;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion.Skill;
import java.util.Collection;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cambia las skills activas de un curso. Si el conjunto cambió no expira la
 * calibración vigente: esta sigue gobernando con las versiones de su foto, y
 * el resultado avisa que hace falta recalibrar para usar el nuevo conjunto. */
@Service
public class EvaluatorSkillsService {
  /** Catálogo de skills y su activación por curso. */
  private final EvaluatorCourseSkillsPort repository;
  /** Expiración de las calibraciones activas. */
  private final CalibrationExpirationService expiration;

  /** @param repositoryParam catálogo de skills y activación por curso
   * @param expirationParam expiración de calibraciones activas */
  public EvaluatorSkillsService(
      EvaluatorCourseSkillsPort repositoryParam, CalibrationExpirationService expirationParam) {
    this.repository = repositoryParam;
    this.expiration = expirationParam;
  }

  /** Reemplaza las skills activas del curso. Toma antes un lock del curso, así
   * dos cambios simultáneos se aplican de a uno.
   * @param courseId curso a actualizar
   * @param activeKeys claves de las skills que deben quedar activas
   * @return el cambio: si el conjunto cambió y si hay que recalibrar */
  @Transactional
  public SkillsChange replaceCourseSkills(UUID courseId, Collection<String> activeKeys) {
    return replaceCourseSkills(courseId, activeKeys, null);
  }

  /** Replaces course skills visible to the acting teacher. La calibración vigente
   * no se expira: si el conjunto cambió y hay una vigente, el resultado indica
   * que hace falta recalibrar.
   * @param courseId course to update
   * @param activeKeys keys to activate
   * @param callerUserId acting teacher, or null for public-only callers
   * @return el cambio: si el conjunto cambió y si hay que recalibrar
   */
  @Transactional
  public SkillsChange replaceCourseSkills(
      UUID courseId, Collection<String> activeKeys, UUID callerUserId) {
    repository.lockCourse(courseId);
    EvaluatorSkillSetVersion before = versionOf(courseId);
    repository.updateCourseSkills(courseId, activeKeys, callerUserId);
    boolean changed = !before.equals(versionOf(courseId));
    return new SkillsChange(changed, changed && expiration.hasActiveCalibration(courseId));
  }

  /** Resultado de cambiar las skills de un curso.
   * @param changed true si el conjunto de skills activas cambió
   * @param recalibrationRequired true si hay una calibración vigente que debe recalibrarse */
  public record SkillsChange(boolean changed, boolean recalibrationRequired) { }

  private EvaluatorSkillSetVersion versionOf(UUID courseId) {
    return EvaluatorSkillSetVersion.of(
        repository.findActiveSkills(courseId).stream()
            .map(s -> new Skill(s.skillKey(), s.systemInstruction()))
            .toList());
  }
}
