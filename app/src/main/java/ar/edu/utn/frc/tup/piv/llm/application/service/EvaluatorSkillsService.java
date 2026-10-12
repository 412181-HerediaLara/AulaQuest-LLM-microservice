package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluatorSkillSetVersion.Skill;
import java.util.Collection;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Cambia las skills activas de un curso y expira su calibración vigente si el
 * conjunto cambió, porque lo calibrado ya no es lo que se evaluaría. */
@Service
public class EvaluatorSkillsService {
  /** Catálogo de skills y su activación por curso. */
  private final EvaluatorSkillRepository repository;
  /** Expiración de las calibraciones activas. */
  private final CalibrationExpirationService expiration;

  /** @param repositoryParam catálogo de skills y activación por curso
   * @param expirationParam expiración de calibraciones activas */
  public EvaluatorSkillsService(
      EvaluatorSkillRepository repositoryParam, CalibrationExpirationService expirationParam) {
    this.repository = repositoryParam;
    this.expiration = expirationParam;
  }

  /** Reemplaza las skills activas del curso. Si el conjunto resultante difiere
   * del anterior, expira la calibración activa del curso. Toma antes un lock
   * del curso, así dos cambios simultáneos se aplican de a uno.
   * @param courseId curso a actualizar
   * @param activeKeys claves de las skills que deben quedar activas
   * @return true si el conjunto de skills activas cambió */
  @Transactional
  public boolean replaceCourseSkills(UUID courseId, Collection<String> activeKeys) {
    repository.lockCourse(courseId);
    EvaluatorSkillSetVersion before = versionOf(courseId);
    repository.updateCourseSkills(courseId, activeKeys);
    boolean changed = !before.equals(versionOf(courseId));
    if (changed) {
      expiration.expireBySkills(courseId);
    }
    return changed;
  }

  private EvaluatorSkillSetVersion versionOf(UUID courseId) {
    return EvaluatorSkillSetVersion.of(
        repository.findActiveByCourse(courseId).stream()
            .map(s -> new Skill(s.skillKey(), s.systemInstruction()))
            .toList());
  }
}
