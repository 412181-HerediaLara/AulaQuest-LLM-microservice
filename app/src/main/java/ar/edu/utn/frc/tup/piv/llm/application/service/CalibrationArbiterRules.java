package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import java.util.ArrayList;
import java.util.List;

/** Reglas que el árbitro de una calibración puede citar: la rúbrica y cada skill
 * activa, que es donde viven las reglas de desempate. */
final class CalibrationArbiterRules {
  /** Identificador de la regla de la rúbrica. */
  static final String RUBRIC_RULE = "rubrica";
  /** Prefijo del identificador de la regla de una skill. */
  static final String SKILL_PREFIX = "skill-";

  private CalibrationArbiterRules() { }

  /** @param rubric rúbrica tal como la ven los evaluadores
   * @param skills skills activas de la corrida
   * @return las reglas vigentes; la de la rúbrica primero */
  static List<ArbiterRule> of(String rubric, List<CalibrationEvaluatorSkill> skills) {
    List<ArbiterRule> rules = new ArrayList<>();
    if (rubric != null && !rubric.isBlank()) {
      rules.add(new ArbiterRule(RUBRIC_RULE, null, "Las anclas y descriptores de la rúbrica:\n" + rubric));
    }
    int position = 0;
    for (CalibrationEvaluatorSkill skill : skills == null ? List.<CalibrationEvaluatorSkill>of() : skills) {
      position++;
      if (skill.systemInstruction() != null && !skill.systemInstruction().isBlank()) {
        rules.add(new ArbiterRule(SKILL_PREFIX + position, null,
            "Skill " + skill.name() + ":\n" + skill.systemInstruction()));
      }
    }
    return List.copyOf(rules);
  }
}
