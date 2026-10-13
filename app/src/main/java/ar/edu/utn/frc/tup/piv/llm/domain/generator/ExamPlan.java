package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Plan del parcial: un lugar por pregunta, calculado por código.
 *
 * @param slots lugares ordenados por tipo
 */
public record ExamPlan(List<PlanSlot> slots) {

  /** Copia defensiva de la lista. */
  public ExamPlan {
    slots = List.copyOf(slots);
  }

  /** @return cantidad de preguntas del plan */
  public int size() {
    return slots.size();
  }

  /** @return lugares por tipo, con todos los tipos presentes */
  public Map<QuestionType, Integer> countByType() {
    Map<QuestionType, Integer> counts = new EnumMap<>(QuestionType.class);
    for (QuestionType type : QuestionType.values()) {
      counts.put(type, 0);
    }
    slots.forEach(slot -> counts.merge(slot.type(), 1, Integer::sum));
    return counts;
  }

  /** @return lugares por dificultad, con todos los niveles presentes */
  public Map<Difficulty, Integer> countByDifficulty() {
    Map<Difficulty, Integer> counts = new EnumMap<>(Difficulty.class);
    for (Difficulty difficulty : Difficulty.values()) {
      counts.put(difficulty, 0);
    }
    slots.forEach(slot -> counts.merge(slot.difficulty(), 1, Integer::sum));
    return counts;
  }
}
