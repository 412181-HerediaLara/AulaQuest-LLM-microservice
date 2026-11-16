package ar.edu.utn.frc.tup.piv.llm.application.skill;

import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Topes de contexto de las skills que entran en un prompt. Una skill que no
 * entra se rechaza al subirla o adjuntarla (422); el evaluador solo omite
 * una skill ya guardada por encima de estos topes, como defensa para datos
 * anteriores a la regla. */
@Component
public class SkillContextLimits {
  /** Tope por defecto de la instrucción de una skill, en code points. */
  public static final int DEFAULT_MAX_CHARS_PER_SKILL = 4000;
  /** Tope por defecto de la sección de skills completa, en code points. */
  public static final int DEFAULT_MAX_TOTAL_CHARS = 12000;
  /** Topes por defecto para los constructores sin configuración. */
  public static final SkillContextLimits DEFAULTS =
      new SkillContextLimits(DEFAULT_MAX_CHARS_PER_SKILL, DEFAULT_MAX_TOTAL_CHARS);

  /** Tope de la instrucción de una skill. */
  private final int maxCharsPerSkill;
  /** Tope de la sección completa de skills. */
  private final int maxTotalChars;

  /** @param maxCharsPerSkillParam tope de la instrucción de una skill
   * @param maxTotalCharsParam tope de la sección completa */
  public SkillContextLimits(
      @Value("${llm.evaluation.skills.max-chars-per-skill:4000}") int maxCharsPerSkillParam,
      @Value("${llm.evaluation.skills.max-total-chars:12000}") int maxTotalCharsParam) {
    this.maxCharsPerSkill = maxCharsPerSkillParam;
    this.maxTotalChars = maxTotalCharsParam;
  }

  /** @return tope de la instrucción de una skill, en code points */
  public int maxCharsPerSkill() {
    return maxCharsPerSkill;
  }

  /** @return tope de la sección completa, en code points */
  public int maxTotalChars() {
    return maxTotalChars;
  }

  /** Rechaza una skill cuyo Markdown no entra en el tope por skill.
   * @param label nombre de la skill para el mensaje
   * @param markdown instrucción de la skill
   * @throws SkillContextLimitException si supera el tope */
  public void requireSkillFits(String label, String markdown) {
    int chars = SkillPromptSection.skillChars(markdown);
    if (chars > maxCharsPerSkill) {
      throw new SkillContextLimitException("La skill " + label + " tiene " + chars
          + " caracteres; el máximo es " + maxCharsPerSkill);
    }
  }

  /** Rechaza un conjunto de skills cuya sección no entra en el tope total.
   * @param entries skills que quedarían adjuntas
   * @throws SkillContextLimitException si la sección supera el tope */
  public void requireSectionFits(List<SkillPromptSection.Entry> entries) {
    int chars = SkillPromptSection.sectionChars(entries);
    if (chars > maxTotalChars) {
      throw new SkillContextLimitException("Las skills del curso ocupan " + chars
          + " caracteres en el prompt; el máximo es " + maxTotalChars);
    }
  }
}
