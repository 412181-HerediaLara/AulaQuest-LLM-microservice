package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.UntrustedText;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Prompt y lectura de la nota explicada de producción (US #4423): además
 * del puntaje, el evaluador da una justificación breve por dimensión y su
 * confianza. Calibración y shadow siguen usando {@link EvaluatorPrompt}. */
public final class ExplainedEvaluatorPrompt {
  /** Campo del JSON con la justificación de cada dimensión. */
  public static final String JUSTIFICATION = "justification";
  /** Campo del JSON con la confianza del evaluador. */
  public static final String CONFIDENCE = "confidence";
  /** Decimales con que se guarda la confianza. */
  private static final int CONFIDENCE_SCALE = 2;
  /** Instrucción que se agrega al prompt de la rúbrica. */
  private static final String FORMAT =
      "\nAdemás de esas claves de puntaje, el mismo JSON debe incluir:\n"
          + "- \"" + JUSTIFICATION + "\": un objeto con exactamente las mismas claves y, para"
          + " cada una, una justificación breve en castellano (máximo 280 caracteres), basada"
          + " solo en lo que se observa en la transcripción.\n"
          + "- \"" + CONFIDENCE + "\": tu confianza en esta evaluación, un número entre 0 y 1.\n"
          + "No incluyas texto fuera del JSON.\n";

  /** Encabezado del prompt detallado del docente, igual que en calibración. */
  private static final String TEACHER_HEADING = "\nINSTRUCCIONES DOCENTE:\n";

  private ExplainedEvaluatorPrompt() { }

  /** @param teacherPrompt prompt detallado aprobado; null o vacío si no hay
   * @return la sección delimitada, o vacío para dejar el prompt igual */
  public static String teacherSection(String teacherPrompt) {
    if (teacherPrompt == null || teacherPrompt.isBlank()) {
      return "";
    }
    return TEACHER_HEADING + UntrustedText.teacherPrompt(teacherPrompt) + '\n';
  }

  /** @param dimensions dimensiones y pesos de la rúbrica efectiva
   * @return el prompt de la rúbrica más la instrucción del formato explicado */
  public static EvaluatorPrompt.Rendered render(List<EffectiveDimension> dimensions) {
    return render(dimensions, "");
  }

  /** @param dimensions dimensiones y pesos de la rúbrica efectiva
   * @param skillSection directivas de las skills del curso; vacío si no hay
   * @return la rúbrica, las directivas y la instrucción del formato */
  public static EvaluatorPrompt.Rendered render(
      List<EffectiveDimension> dimensions, String skillSection) {
    EvaluatorPrompt.Rendered base = EvaluatorPrompt.renderEffective(dimensions);
    return new EvaluatorPrompt.Rendered(
        base.systemPrompt() + skillSection + FORMAT, base.weights());
  }

  /** @param node respuesta del evaluador, ya validada por el schema
   * @param expectedKeys claves de la rúbrica
   * @return puntajes, justificaciones y confianza */
  public static ExplainedScores parse(JsonNode node, Set<String> expectedKeys) {
    ObjectNode scoresOnly = node.deepCopy();
    scoresOnly.remove(List.of(JUSTIFICATION, CONFIDENCE));
    Map<String, Integer> scores = EvaluatorPrompt.scoresFrom(scoresOnly, expectedKeys);
    JsonNode texts = node.get(JUSTIFICATION);
    Map<String, String> justifications = new LinkedHashMap<>();
    for (String key : scores.keySet()) {
      JsonNode text = texts == null ? null : texts.get(key);
      if (text == null || !text.isTextual() || text.asText().isBlank()) {
        throw new IllegalStateException("Falta la justificación de " + key);
      }
      justifications.put(key, text.asText().strip());
    }
    JsonNode confidence = node.get(CONFIDENCE);
    if (confidence == null || !confidence.isNumber()) {
      throw new IllegalStateException("Falta la confianza del evaluador");
    }
    return new ExplainedScores(
        scores,
        justifications,
        confidence.decimalValue().setScale(CONFIDENCE_SCALE, RoundingMode.HALF_UP));
  }

  /** @param scores puntaje entero por dimensión
   * @param justifications justificación breve por dimensión
   * @param confidence confianza del evaluador, 0.00 a 1.00 */
  public record ExplainedScores(
      Map<String, Integer> scores, Map<String, String> justifications, BigDecimal confidence) {

    /** Copia los mapas para que el resultado sea inmutable. */
    public ExplainedScores {
      scores = Map.copyOf(scores);
      justifications = Map.copyOf(justifications);
    }
  }
}
