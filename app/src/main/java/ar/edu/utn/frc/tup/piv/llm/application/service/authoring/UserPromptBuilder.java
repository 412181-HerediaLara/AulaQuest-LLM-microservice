package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedText;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Arma, sin IA, el user prompt que el docente acepta, edita o rechaza. Solo
 * dice qué y cómo evaluar; el formato de salida vive en el system prompt. */
public final class UserPromptBuilder {
  /** Plantilla pública por diseño; viaja como versión del prompt aprobado. */
  public static final String TEMPLATE_VERSION = "user-prompt-template-v1";
  /** Largo máximo del user prompt. */
  public static final int MAX_PROMPT = 4000;
  /** Plantilla cargada. */
  private static final String TEMPLATE = AuthoringPrompts.load(TEMPLATE_VERSION + ".txt");
  /** Caracteres de control, salvo salto de línea, retorno y tabulación. */
  private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\\n\\r\\t]]");

  private UserPromptBuilder() {
  }

  /** @param dimensions dimensiones ya validadas
   * @param caseCount casos a pedir, de {@value RubricBundle#MIN_CASES} a
   *     {@value RubricBundle#MAX_CASES}
   * @return el user prompt sugerido */
  public static String build(List<DimensionDraft> dimensions, int caseCount) {
    requireCaseCount(caseCount);
    String lines = dimensions.stream()
        .map(d -> "- " + d.name() + " (clave " + d.key() + ", peso " + d.weight().stripTrailingZeros().toPlainString()
            + " %)")
        .collect(Collectors.joining("\n"));
    return accepted(TEMPLATE.replace("{{DIMENSIONES}}", lines).replace("{{CASOS}}", Integer.toString(caseCount)));
  }

  /** @param caseCount casos pedidos
   * @return los mismos casos, si están entre {@value RubricBundle#MIN_CASES} y
   *     {@value RubricBundle#MAX_CASES}
   * @throws IllegalArgumentException si están fuera de ese rango */
  public static int requireCaseCount(int caseCount) {
    if (caseCount < RubricBundle.MIN_CASES || caseCount > RubricBundle.MAX_CASES) {
      throw new IllegalArgumentException(
          "case_count must be between " + RubricBundle.MIN_CASES + " and " + RubricBundle.MAX_CASES);
    }
    return caseCount;
  }

  /** @param prompt user prompt que aceptó o editó el docente
   * @return el mismo texto, sin marcas de nuestras etiquetas
   * @throws IllegalArgumentException si está vacío, es largo o tiene controles */
  public static String accepted(String prompt) {
    if (prompt == null || prompt.isBlank()) {
      throw new IllegalArgumentException("user_prompt is required");
    }
    if (prompt.length() > MAX_PROMPT) {
      throw new IllegalArgumentException("user_prompt must have at most 4000 characters");
    }
    if (CONTROL.matcher(prompt).find()) {
      throw new IllegalArgumentException("user_prompt must not contain control characters");
    }
    return UntrustedText.neutralize(prompt);
  }

  /** @param prompt user prompt aceptado
   * @param dimensions dimensiones del pedido
   * @param caseCount casos pedidos
   * @return si el texto quedó igual al que arma la plantilla; {@code false}
   *     si la plantilla no se puede armar con esos datos */
  public static boolean untouched(String prompt, List<DimensionDraft> dimensions, int caseCount) {
    try {
      return build(dimensions, caseCount).equals(prompt);
    } catch (IllegalArgumentException cannotBuild) {
      return false;
    }
  }
}
