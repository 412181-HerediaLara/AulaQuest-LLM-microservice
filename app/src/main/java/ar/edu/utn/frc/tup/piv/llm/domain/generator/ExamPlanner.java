package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Convierte los parámetros del pedido en un plan por tipo y dificultad. Lo
 * calcula código y no el modelo: las cantidades son exactas.
 */
public final class ExamPlanner {

  /** Validador de los parámetros. */
  private final GenerationRequestValidator validator;

  /** @param validatorParam validador de los parámetros del pedido */
  public ExamPlanner(GenerationRequestValidator validatorParam) {
    this.validator = validatorParam;
  }

  /**
   * Arma el plan del parcial.
   *
   * @param request cantidad y proporciones pedidas
   * @return un lugar por pregunta
   */
  public ExamPlan plan(PlanRequest request) {
    validator.validatePlan(request);
    if (!request.distribution().isEmpty()) {
      return new ExamPlan(exactSlots(request.distribution()));
    }
    Map<QuestionType, Integer> typeCounts =
        Apportionment.largestRemainder(
            request.total(), weights(request.typePercent(), QuestionType.values()));
    Map<Difficulty, Integer> difficultyCounts =
        Apportionment.largestRemainder(
            request.total(), weights(request.difficultyPercent(), Difficulty.values()));
    int[] sizes = difficultyCounts.values().stream().mapToInt(Integer::intValue).toArray();
    int[] sequence = Apportionment.interleave(sizes);
    List<PlanSlot> slots = new ArrayList<>();
    int next = 0;
    for (Map.Entry<QuestionType, Integer> entry : typeCounts.entrySet()) {
      slots.addAll(slotsOf(entry.getKey(), sequence, next, entry.getValue()));
      next += entry.getValue();
    }
    return new ExamPlan(slots);
  }

  /**
   * Los lugares de una distribución, en el orden de las preguntas del borrador.
   *
   * @param distribution cantidades y formas pedidas
   * @return un lugar por pregunta, por tipo y dificultad
   */
  public static List<PlanSlot> exactSlots(List<TypeDistribution> distribution) {
    List<PlanSlot> slots = new ArrayList<>();
    for (TypeDistribution row : distribution) {
      Iterator<ChoiceConfig> choices = row.choices().iterator();
      for (Difficulty difficulty : Difficulty.values()) {
        IntStream.range(0, row.count(difficulty))
            .forEach(
                position ->
                    slots.add(
                        new PlanSlot(
                            row.type(), difficulty, choices.hasNext() ? choices.next() : null)));
      }
    }
    return slots;
  }

  // Un tipo ocupa un tramo contiguo de la secuencia de dificultades
  // intercaladas.
  private static List<PlanSlot> slotsOf(
      QuestionType type, int[] sequence, int from, int count) {
    Difficulty[] levels = Difficulty.values();
    return IntStream.range(from, from + count)
        .mapToObj(position -> new PlanSlot(type, levels[sequence[position]]))
        .toList();
  }

  @SafeVarargs
  private static <E extends Enum<E>> Map<E, Long> weights(
      Map<E, Integer> percents, E... values) {
    Map<E, Long> weights = new LinkedHashMap<>();
    for (E value : values) {
      weights.put(value, (long) percents.getOrDefault(value, 0));
    }
    return weights;
  }
}
