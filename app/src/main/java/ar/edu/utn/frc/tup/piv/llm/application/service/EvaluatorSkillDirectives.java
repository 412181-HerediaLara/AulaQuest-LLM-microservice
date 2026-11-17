package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillPromptSection;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Directivas de las skills activas del curso que entran en el prompt del
 * evaluador de intentos (US #7638). Sin curso o sin skills, no
 * agrega nada: el prompt queda igual. Solo lee; un fallo degrada a ninguna.
 * Cada skill entra con su Markdown, entre etiquetas propias y tratada como
 * dato (ver {@link SkillPromptSection}). */
@Component
public class EvaluatorSkillDirectives {
  /** Encabezado de la sección de directivas dentro del prompt de sistema. */
  static final String HEADING = SkillPromptSection.EVALUATOR_HEADING;
  /** Logger para las directivas omitidas y los fallos de lectura. */
  private static final Logger LOG = LoggerFactory.getLogger(EvaluatorSkillDirectives.class);

  /** Catálogo y activación de skills por curso. */
  private final EvaluatorSkillDirectivePort skills;
  /** Tope de caracteres de la instrucción de una skill. */
  private final int maxCharsPerSkill;
  /** Tope de caracteres de la sección completa de skills. */
  private final int maxTotalChars;

  /** @param skillsParam catálogo y activación de skills por curso
   * @param maxCharsPerSkillParam tope de caracteres por instrucción
   * @param maxTotalCharsParam tope de caracteres de la sección completa */
  public EvaluatorSkillDirectives(
      EvaluatorSkillDirectivePort skillsParam,
      @Value("${llm.evaluation.skills.max-chars-per-skill:4000}") int maxCharsPerSkillParam,
      @Value("${llm.evaluation.skills.max-total-chars:12000}") int maxTotalCharsParam) {
    this.skills = skillsParam;
    this.maxCharsPerSkill = maxCharsPerSkillParam;
    this.maxTotalChars = maxTotalCharsParam;
  }

  /** @param courseCohortId curso/cohorte del intento evaluado
   * @return las directivas que entran, ordenadas por clave; vacías si no hay */
  public Resolved resolve(UUID courseCohortId) {
    return resolve(courseCohortId, null);
  }

  /** Skills de la misma calibración que rige la rúbrica (la del desafío si está
   * aprobada o congelada, si no la del curso); sin foto vigente, los adjuntos
   * actuales del curso.
   * @param courseCohortId curso/cohorte del intento evaluado
   * @param challengeId desafío del intento; null si es de curso
   * @return las directivas que entran, por orden de ejecución; vacías si no hay */
  public Resolved resolve(UUID courseCohortId, UUID challengeId) {
    if (courseCohortId == null) {
      return Resolved.NONE;
    }
    List<EvaluatorSkillDirective> active;
    try {
      active = skills.findGovernedDirectives(courseCohortId, challengeId)
          .orElseGet(() -> skills.findActiveDirectives(courseCohortId));
    } catch (RuntimeException failure) {
      // Sin skills se sigue evaluando con la rúbrica: no se frena la nota.
      LOG.warn("No se pudieron leer las skills del curso {}; se evalúa sin ellas [error={}]",
          courseCohortId, failure.getClass().getSimpleName());
      // El stack solo a DEBUG: sirve para diagnosticar un error de
      // programación.
      LOG.debug("Detalle del fallo al leer las skills del curso {}", courseCohortId, failure);
      return Resolved.NONE;
    }
    return withinLimits(courseCohortId, active);
  }

  private static SkillPromptSection.Entry entryOf(EvaluatorSkillDirective skill, String markdown) {
    return new SkillPromptSection.Entry(skill.name(), markdown);
  }

  private boolean exceedsLimits(List<SkillPromptSection.Entry> included, SkillPromptSection.Entry entry) {
    List<SkillPromptSection.Entry> candidate = new ArrayList<>(included);
    candidate.add(entry);
    return SkillPromptSection.codePoints(entry.markdown()) > maxCharsPerSkill
        || SkillPromptSection.sectionChars(candidate) > maxTotalChars;
  }

  /** Topes en code points sobre la sección entera del prompt. Una skill que
   * no entra se omite entera (cortada cambia de sentido): defensa para datos
   * anteriores a la regla de alta.
   * @param courseCohortId curso/cohorte, solo para el aviso de omitidas
   * @param active skills activas del curso, ordenadas por clave
   * @return las directivas que entran; vacías si no entra ninguna */
  private Resolved withinLimits(UUID courseCohortId, List<EvaluatorSkillDirective> active) {
    List<SkillPromptSection.Entry> included = new ArrayList<>();
    List<String> omitted = new ArrayList<>();
    for (EvaluatorSkillDirective skill : active) {
      String markdown = SkillPromptSection.normalize(skill.systemInstruction());
      if (markdown.isEmpty()) {
        continue;
      }
      SkillPromptSection.Entry entry = entryOf(skill, markdown);
      if (exceedsLimits(included, entry)) {
        omitted.add(skill.skillKey());
        continue;
      }
      included.add(entry);
    }
    if (!omitted.isEmpty()) {
      LOG.warn("Skills del curso {} omitidas del prompt por superar el límite de contexto: {}",
          courseCohortId, omitted);
    }
    if (included.isEmpty()) {
      return Resolved.NONE;
    }
    List<String> instructions = included.stream().map(SkillPromptSection.Entry::markdown).toList();
    return new Resolved(SkillPromptSection.evaluatorSection(included), instructions);
  }

  /** @param section texto que se agrega al prompt de sistema; vacío si no hay
   * @param instructions instrucciones incluidas, para el control de fugas */
  public record Resolved(String section, List<String> instructions) {
    /** Sin directivas: el prompt queda igual. */
    public static final Resolved NONE = new Resolved("", List.of());

    /** Copia la lista para que el resultado sea inmutable. */
    public Resolved {
      instructions = List.copyOf(instructions);
    }
  }
}
