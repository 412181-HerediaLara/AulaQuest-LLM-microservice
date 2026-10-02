package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** El prompt del evaluador armado desde una rúbrica y el parseo de su respuesta.
 * Lo comparten la calibración ({@link CalibrationEvaluationRunner}) y el shadow
 * del evaluador (E-31), para que ambos midan exactamente lo mismo. */
public final class EvaluatorPrompt {
  /** Capacidad inicial del prompt: encabezado fijo más margen para las cinco
   * líneas de dimensión que se le agregan. */
  private static final int PROMPT_INITIAL_CAPACITY = 700;

  private EvaluatorPrompt() { }

  /** El prompt de sistema y los pesos enteros por dimensión.
   * @param systemPrompt prompt de sistema con las instrucciones y criterios
   * @param weights peso entero (0-100) por dimensión, redondeado de la rúbrica */
  public record Rendered(String systemPrompt, Map<String, Integer> weights) {
    /** @return vista de pesos convertida a enum Dimension para compatibilidad */
    public Map<Dimension, Integer> dimensionWeights() {
      Map<Dimension, Integer> enumWeights = new EnumMap<>(Dimension.class);
      for (Dimension dim : Dimension.values()) {
        Integer weight = weights.get(dim.name().toLowerCase(Locale.ROOT));
        if (weight != null) {
          enumWeights.put(dim, weight);
        }
      }
      return enumWeights;
    }
  }

  /** Renderiza el prompt del evaluador desde una lista de dimensiones efectivas.
   * @param dimensions dimensiones y pesos de la rúbrica a renderizar
   * @return prompt de sistema y pesos enteros por dimensión */
  public static Rendered renderEffective(List<EffectiveRubricResolver.EffectiveDimension> dimensions) {
    Map<String, Integer> weights = new LinkedHashMap<>();
    List<String> keys = dimensions.stream().map(EffectiveRubricResolver.EffectiveDimension::key).toList();
    String keysList = String.join(", ", keys);

    StringBuilder prompt = new StringBuilder(PROMPT_INITIAL_CAPACITY);
    boolean isDefaultFive = keys.size() == Dimension.values().length
        && keys.containsAll(List.of("autonomy", "clarity", "progression", "compliance", "efficiency"));
    if (isDefaultFive) {
      prompt.append(
          "Eres un evaluador que puntúa una transcripción de tutoría en cinco dimensiones,"
              + " cada una de 0 a 100. Respondé únicamente un JSON con las cinco claves en"
              + " minúscula: autonomy, clarity, progression, compliance, efficiency.\n\n");
    } else {
      prompt.append(
          "Eres un evaluador que puntúa una transcripción de tutoría según las N dimensiones que"
              + " define esta rúbrica, cada una de 0 a 100. Respondé únicamente un JSON con exactamente"
              + " estas claves en minúscula: ")
          .append(keysList)
          .append(". No agregues ni omitas ninguna.\n\n");
    }

    for (var dimension : dimensions) {
      weights.put(
          dimension.key(), dimension.weight().setScale(0, RoundingMode.HALF_UP).intValueExact());
      prompt
          .append("- ")
          .append(dimension.key().toLowerCase(Locale.ROOT))
          .append(" (peso ")
          .append(dimension.weight())
          .append("): ")
          .append(dimension.criterion());
      if (dimension.anchors() != null) {
        prompt.append(" Anclas: ").append(dimension.anchors());
      }
      prompt.append('\n');
    }
    return new Rendered(prompt.toString(), weights);
  }

  /** @param dimensions dimensiones y pesos de la rúbrica a renderizar
   * @return prompt de sistema y pesos enteros por dimensión */
  public static Rendered render(List<RubricDraftService.DimensionInput> dimensions) {
    List<EffectiveRubricResolver.EffectiveDimension> effective =
        dimensions.stream()
            .map(
                d ->
                    new EffectiveRubricResolver.EffectiveDimension(
                        d.key().name().toLowerCase(Locale.ROOT),
                        d.label(),
                        d.criterion(),
                        d.anchors(),
                        d.weight(),
                        EffectiveRubricResolver.EffectiveDimension.Origin.INSTITUTIONAL))
            .toList();
    return renderEffective(effective);
  }

  /** @param challengeContext contexto del desafío evaluado
   * @param transcript transcripción del intento a evaluar
   * @return prompt de usuario con contexto y transcripción */
  public static String userPrompt(JsonNode challengeContext, JsonNode transcript) {
    return "CONTEXTO DEL DESAFÍO:\n" + challengeContext + "\n\nTRANSCRIPCIÓN:\n" + transcript;
  }

  /** Extrae las dimensiones de un JSON de puntajes validando contra claves.
   * @param node JSON con las dimensiones como claves
   * @param expectedKeys claves de dimensiones esperadas
   * @return puntaje entero por dimensión */
  public static Map<String, Integer> scoresFrom(JsonNode node, java.util.Set<String> expectedKeys) {
    if (node == null || !node.isObject()) {
      throw new IllegalStateException("El JSON de puntajes no es un objeto");
    }
    // Verificar que no haya claves no esperadas
    var fields = node.fieldNames();
    while (fields.hasNext()) {
      String actualKey = fields.next();
      boolean matchesExpected = expectedKeys.stream().anyMatch(
          k -> k.equalsIgnoreCase(actualKey) || k.equals(actualKey));
      if (!matchesExpected) {
        throw new IllegalStateException("Clave no esperada en los puntajes: " + actualKey);
      }
    }
    Map<String, Integer> scores = new LinkedHashMap<>();
    for (String key : expectedKeys) {
      JsonNode value = node.get(key.toLowerCase(Locale.ROOT));
      if (value == null) {
        value = node.get(key.toUpperCase(Locale.ROOT));
      }
      if (value == null) {
        value = node.get(key);
      }
      if (value == null || !value.isIntegralNumber()) {
        throw new IllegalStateException("Falta la dimensión " + key + " en los puntajes");
      }
      scores.put(key, value.intValue());
    }
    return scores;
  }

  /** Las cinco dimensiones enteras de un JSON de puntajes; falla si falta
   * alguna. Acepta las claves en minúscula (respuesta del evaluador) y en
   * mayúscula (notas humanas guardadas en el golden set).
   * @param node JSON con las cinco dimensiones como claves
   * @return puntaje entero por dimensión */
  public static Map<Dimension, Integer> scoresFrom(JsonNode node) {
    Map<Dimension, Integer> scores = new EnumMap<>(Dimension.class);
    for (Dimension dimension : Dimension.values()) {
      JsonNode value = node.get(dimension.name().toLowerCase(Locale.ROOT));
      if (value == null) {
        value = node.get(dimension.name());
      }
      if (value == null || !value.isIntegralNumber()) {
        throw new IllegalStateException("Falta la dimensión " + dimension + " en los puntajes");
      }
      scores.put(dimension, value.intValue());
    }
    return scores;
  }
}
