package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;

/**
 * Borrador de preguntas de un pedido: un resultado por lugar del plan, en el
 * orden del plan, más lo que se usó para generarlo.
 *
 * @param questions resultado de cada lugar del plan
 * @param usage modelo, versión del prompt y consumo
 */
public record GeneratedDraft(List<QuestionDraft> questions, ModelUsage usage) {

  /** Copia defensiva de la lista. */
  public GeneratedDraft {
    questions = List.copyOf(questions);
  }

  /** @return las preguntas que salieron bien */
  public List<GeneratedQuestion> generated() {
    return questions.stream().filter(draft -> !draft.failed()).map(QuestionDraft::question).toList();
  }

  /** @return los lugares que quedaron fallidos */
  public List<QuestionDraft> failed() {
    return questions.stream().filter(QuestionDraft::failed).toList();
  }
}
