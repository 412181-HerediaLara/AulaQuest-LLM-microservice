package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository.EvaluatorSkill;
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
  private final EvaluatorSkillRepository skills;

  /** @param skillsParam catálogo de skills y versión registrada por corrida */
  public CalibrationSkillsVersions(EvaluatorSkillRepository skillsParam) {
    this.skills = skillsParam;
  }

  /** Lee las skills activas del curso y registra su versión en la corrida.
   * @param runId corrida que empieza
   * @param courseId curso de la corrida
   * @return las skills activas del curso en este momento */
  public List<EvaluatorSkill> beginRun(UUID runId, UUID courseId) {
    List<EvaluatorSkill> active = skills.findActiveByCourse(courseId);
    skills.saveRunSkillsVersion(runId, versionOf(active).hash());
    return active;
  }

  /** Toma el lock de las skills del curso hasta el fin de la transacción: un
   * cambio de skills simultáneo espera, o termina antes y queda a la vista.
   * @param courseId curso de la corrida */
  public void lockCourse(UUID courseId) {
    skills.lockCourse(courseId);
  }

  /** Indica si el curso cambió sus skills desde que empezó la corrida. Una
   * corrida sin versión registrada nunca figura como desactualizada.
   * @param runId corrida a consultar
   * @param courseId curso de la corrida
   * @return true si la versión registrada difiere de la actual */
  public boolean isOutdated(UUID runId, UUID courseId) {
    return skills
        .findRunSkillsVersion(runId)
        .map(recorded -> !recorded.equals(versionOf(skills.findActiveByCourse(courseId)).hash()))
        .orElse(false);
  }

  private static EvaluatorSkillSetVersion versionOf(List<EvaluatorSkill> active) {
    return EvaluatorSkillSetVersion.of(
        active.stream().map(s -> new Skill(s.skillKey(), s.systemInstruction())).toList());
  }
}
