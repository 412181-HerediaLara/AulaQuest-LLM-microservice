package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorSkillRepository.EvaluatorSkill;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Arma los prompts de evaluación (rúbrica estándar y modular) y parsea la
 * respuesta JSON del proveedor a puntajes por dimensión. */
final class CalibrationEvaluationPrompts {

  /** Puntaje máximo válido por dimensión. */
  private static final int MAX_DIMENSION_SCORE = 100;
  /** Capacidad inicial del builder del prompt modular. */
  private static final int MODULAR_PROMPT_INITIAL_CAPACITY = 400;
  /** Largo de la fence ```json que puede envolver la respuesta. */
  private static final int JSON_FENCE_LENGTH = "```json".length();
  /** Largo de la fence ``` genérica que puede envolver la respuesta. */
  private static final int MARKDOWN_FENCE_LENGTH = "```".length();

  /** Usado para parsear la respuesta JSON del proveedor. */
  private final ObjectMapper json;

  CalibrationEvaluationPrompts(ObjectMapper jsonParam) {
    this.json = jsonParam;
  }

  /** @param rubric rúbrica estándar aplicable
   * @param item caso a evaluar
   * @return prompt para el proveedor */
  String prompt(String rubric, CalibrationRunRepository.Case item) {
    return ("Actuás como evaluador pedagógico. Evaluá la conversación y el contexto con esta"
            + " rúbrica:\n%s\nConversación: %s\nContexto: %s\n"
            + "Respondé exclusivamente JSON, sin Markdown, con las cinco claves AUTONOMY, CLARITY,"
            + " PROGRESSION, COMPLIANCE y EFFICIENCY. Cada valor debe ser un entero de 0 a 100.")
        .formatted(rubric, item.transcript(), item.challengeContext());
  }

  /** Arma el prompt de evaluación con rúbrica, instrucciones y habilidades.
   * @param rubric rúbrica aplicable
   * @param item caso a evaluar
   * @param skills habilidades activas
   * @param userPrompt instrucciones docentes
   * @return prompt para el proveedor */
  String promptModular(
      String rubric,
      CalibrationRunRepository.Case item,
      List<EvaluatorSkill> skills,
      String userPrompt) {
    StringBuilder sb = new StringBuilder(MODULAR_PROMPT_INITIAL_CAPACITY);
    sb.append(
            "Actuás como evaluador pedagógico. Evaluá la conversación con esta rúbrica"
                + " personalizada:\n")
        .append(rubric)
        .append('\n');
    if (userPrompt != null && !userPrompt.isBlank()) {
      sb.append("\nINSTRUCCIONES DOCENTE:\n").append(userPrompt).append('\n');
    }
    if (skills != null && !skills.isEmpty()) {
      sb.append("\nHABILIDADES TÉCNICAS ACTIVADAS PARA EL ANÁLISIS:\n");
      for (var s : skills) {
        sb.append("- [").append(s.name()).append("]: ").append(s.systemInstruction()).append('\n');
      }
    }
    sb.append("\nConversación: ")
        .append(item.transcript())
        .append("\nContexto: ")
        .append(item.challengeContext())
        .append(
            "\n"
                + "Respondé exclusivamente JSON, sin Markdown, con las claves de las dimensiones"
                + " evaluadas. Cada valor entero de 0 a 100.");
    return sb.toString();
  }

  /** @param value respuesta cruda del evaluador (rúbrica estándar)
   * @return puntaje entero por dimensión
   * @throws IllegalArgumentException si la respuesta no es JSON válido */
  Map<Dimension, Integer> parseScores(String value) {
    try {
      String clean = value;
      int start = clean.indexOf('{');
      int end = clean.lastIndexOf('}');
      if (start != -1 && end != -1 && end >= start) {
        clean = clean.substring(start, end + 1);
      }
      JsonNode root = json.readTree(clean);
      Map<Dimension, Integer> scores = new EnumMap<>(Dimension.class);
      for (var dimension : Dimension.values()) {
        JsonNode score = root.get(dimension.name());
        if (score == null) {
          score = root.get(dimension.name().toLowerCase(Locale.ROOT));
        }
        if (score == null
            || !score.isIntegralNumber()
            || score.intValue() < 0
            || score.intValue() > MAX_DIMENSION_SCORE) {
          throw new IllegalArgumentException("Puntaje de proveedor inválido");
        }
        scores.put(dimension, score.intValue());
      }
      return Map.copyOf(scores);
    } catch (Exception error) {
      throw new IllegalArgumentException(
          "La respuesta del proveedor no tiene el formato de evaluación requerido", error);
    }
  }

  /** @param value respuesta cruda del evaluador (puede venir con fences de
   *     Markdown)
   * @param dimensionKeys claves de dimensión esperadas
   * @return puntaje entero por dimensión
   * @throws IllegalArgumentException si la respuesta no es JSON válido */
  Map<String, Integer> parseScoresModular(String value, List<String> dimensionKeys) {
    try {
      String clean = stripMarkdown(value);
      JsonNode root = json.readTree(clean);
      Map<String, Integer> scores = new LinkedHashMap<>();
      for (String key : dimensionKeys) {
        JsonNode score = root.get(key);
        if (score == null
            || !score.isIntegralNumber()
            || score.intValue() < 0
            || score.intValue() > MAX_DIMENSION_SCORE) {
          throw new IllegalArgumentException("Puntaje de proveedor inválido");
        }
        scores.put(key, score.intValue());
      }
      return Map.copyOf(scores);
    } catch (Exception error) {
      throw new IllegalArgumentException(
          "La respuesta del proveedor no tiene el formato de evaluación requerido", error);
    }
  }

  private String stripMarkdown(String text) {
    if (text == null) {
      return "";
    }
    String trimmed = text.trim();
    if (trimmed.startsWith("```json")) {
      trimmed = trimmed.substring(JSON_FENCE_LENGTH);
    } else if (trimmed.startsWith("```")) {
      trimmed = trimmed.substring(MARKDOWN_FENCE_LENGTH);
    }
    if (trimmed.endsWith("```")) {
      trimmed = trimmed.substring(0, trimmed.length() - MARKDOWN_FENCE_LENGTH);
    }
    return trimmed.trim();
  }
}
