package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedText;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import java.util.List;
import java.util.Locale;

/** Las reglas que el docente aprobó al resolver casos, tal como las ven A, B y
 * el árbitro. Es la misma sección para la evaluación de un intento y para la
 * calibración, y sale siempre de la foto congelada de la calibración que
 * gobierna: lo que se certifica es lo que se aplica. Cada regla lleva un id
 * citable ({@value #ID_PREFIX}…) que el árbitro puede usar para decidir. */
public final class TeacherRulesSection {
  /** Prefijo del id citable de una regla del docente. */
  public static final String ID_PREFIX = "docente:";
  /** Encabezado de la sección. */
  static final String HEADING = "\nREGLAS DEL DOCENTE (criterios que el docente aprobó al resolver casos anteriores;"
      + " aplicalos cuando correspondan. Cada una tiene un id citable):\n";

  private TeacherRulesSection() { }

  /** @param rules reglas congeladas de la calibración que gobierna
   * @return la sección del prompt, o vacío si no hay reglas */
  public static String of(List<FrozenRule> rules) {
    if (rules == null || rules.isEmpty()) {
      return "";
    }
    StringBuilder lines = new StringBuilder();
    for (FrozenRule rule : rules) {
      lines.append("- [").append(idOf(rule)).append(']');
      if (rule.dimension() != null && !rule.dimension().isBlank()) {
        lines.append(" (").append(rule.dimension().strip().toLowerCase(Locale.ROOT)).append(')');
      }
      lines.append(' ').append(rule.criterion().strip().replaceAll("\\s+", " ")).append('\n');
    }
    return HEADING + UntrustedText.teacherPrompt(lines.toString()) + '\n';
  }

  /** @param rules reglas congeladas de la calibración que gobierna
   * @return las mismas reglas como las que el árbitro puede citar; cada una
   *     aplica a su dimensión, o a todas si no tiene */
  public static List<ArbiterRule> arbiterRules(List<FrozenRule> rules) {
    if (rules == null) {
      return List.of();
    }
    return rules.stream()
        .map(rule -> new ArbiterRule(idOf(rule), rule.dimension(), rule.criterion()))
        .toList();
  }

  private static String idOf(FrozenRule rule) {
    return ID_PREFIX + rule.id();
  }
}
