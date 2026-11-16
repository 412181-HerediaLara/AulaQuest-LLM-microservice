package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import java.util.List;
import java.util.stream.Collectors;

/** Arma, sin IA, el user prompt de los casos de prueba con la rúbrica
 * publicada ya cargada: dimensiones, pesos y niveles. El docente lo acepta,
 * lo edita o lo rechaza. */
final class GoldenCasesPromptBuilder {
  /** Versión de la plantilla; viaja con el prompt aceptado. */
  static final String TEMPLATE_VERSION = "golden-cases-user-prompt-template-v1";
  /** Plantilla cargada. */
  private static final String TEMPLATE = AuthoringPrompts.load(TEMPLATE_VERSION + ".txt");
  /** Largo máximo del criterio de una dimensión dentro del prompt. */
  private static final int MAX_CRITERION = 300;
  /** Largo máximo de la conducta de un nivel dentro del prompt. */
  private static final int MAX_BEHAVIOR = 200;

  private GoldenCasesPromptBuilder() {
  }

  /** @param dimensions dimensiones de la rúbrica publicada
   * @param caseCount casos a pedir, de 3 a 5
   * @return el prompt; si la rúbrica con niveles no entra en el máximo, solo
   *     lleva las dimensiones */
  static String build(List<DimensionCustomInput> dimensions, int caseCount) {
    UserPromptBuilder.requireCaseCount(caseCount);
    String detailed = fill(dimensions, caseCount, true);
    return UserPromptBuilder.accepted(detailed.length() <= UserPromptBuilder.MAX_PROMPT ? detailed
        : fill(dimensions, caseCount, false));
  }

  private static String fill(List<DimensionCustomInput> dimensions, int caseCount, boolean levels) {
    String lines = dimensions.stream().map(d -> line(d, levels)).collect(Collectors.joining("\n"));
    return TEMPLATE.replace("{{DIMENSIONES}}", lines).replace("{{CASOS}}", Integer.toString(caseCount));
  }

  private static String line(DimensionCustomInput dimension, boolean levels) {
    String head = "- " + dimension.label() + " (clave " + dimension.key() + ", peso "
        + dimension.weight().stripTrailingZeros().toPlainString() + " %)";
    if (!levels) {
      return head;
    }
    if (dimension.anchors() == null || dimension.anchors().absent()) {
      return head + ": " + cut(dimension.criterion(), MAX_CRITERION);
    }
    return head + ": " + cut(dimension.criterion(), MAX_CRITERION)
        + "\n    Bajo (" + dimension.anchors().low().referenceScore() + "): " + behavior(dimension.anchors().low())
        + "\n    Medio (" + dimension.anchors().medium().referenceScore() + "): "
        + behavior(dimension.anchors().medium())
        + "\n    Alto (" + dimension.anchors().high().referenceScore() + "): " + behavior(dimension.anchors().high());
  }

  private static String behavior(Anchor anchor) {
    return cut(anchor.behavior(), MAX_BEHAVIOR);
  }

  private static String cut(String text, int max) {
    String clean = text.strip();
    return clean.length() <= max ? clean : clean.substring(0, max - 1).stripTrailing() + "…";
  }
}
