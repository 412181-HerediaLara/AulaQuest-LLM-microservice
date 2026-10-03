package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.Map;

/**
 * Parámetros que determinan el reparto. Un nivel único de dificultad es una
 * mezcla con 100 % en ese nivel.
 *
 * @param total cantidad de preguntas
 * @param typePercent porcentaje entero por tipo; suma 100
 * @param difficultyPercent porcentaje entero por dificultad; suma 100
 */
public record PlanRequest(
    int total, Map<QuestionType, Integer> typePercent, Map<Difficulty, Integer> difficultyPercent) {

  /** Copia defensiva de los mapas. */
  public PlanRequest {
    typePercent = copyOrEmpty(typePercent);
    difficultyPercent = copyOrEmpty(difficultyPercent);
  }

  private static <K> Map<K, Integer> copyOrEmpty(Map<K, Integer> map) {
    return map == null ? Map.of() : Map.copyOf(map);
  }
}
