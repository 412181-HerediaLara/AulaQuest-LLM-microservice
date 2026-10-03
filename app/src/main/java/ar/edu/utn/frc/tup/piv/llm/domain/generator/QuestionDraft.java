package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;

/**
 * Resultado de un lugar del plan: la pregunta o por qué quedó fallida.
 * @param slot lugar del plan que cubre
 * @param fragment fragmento del que debía salir
 * @param question pregunta validada, null si quedó fallida
 * @param failureReasons motivos del último rechazo
 * @param attempts llamadas al modelo que hicieron falta
 */
public record QuestionDraft(
    PlanSlot slot,
    SourceFragment fragment,
    GeneratedQuestion question,
    List<String> failureReasons,
    int attempts) {

  /** Copia defensiva de los motivos. */
  public QuestionDraft {
    failureReasons = copyOrEmpty(failureReasons);
  }

  private static List<String> copyOrEmpty(List<String> list) {
    return list == null ? List.of() : List.copyOf(list);
  }

  /**
   * Lugar resuelto con una pregunta válida.
   *
   * @param assignment lugar del plan y su fragmento
   * @param question pregunta validada
   * @param attempts llamadas al modelo
   * @return borrador de la pregunta
   */
  public static QuestionDraft generated(
      QuestionAssignment assignment, GeneratedQuestion question, int attempts) {
    return new QuestionDraft(assignment.slot(), assignment.fragment(), question, List.of(), attempts);
  }

  /**
   * Lugar que agotó las regeneraciones.
   *
   * @param assignment lugar del plan y su fragmento
   * @param reasons errores del último intento
   * @param attempts llamadas al modelo
   * @return borrador marcado como fallido
   */
  public static QuestionDraft failed(
      QuestionAssignment assignment, List<String> reasons, int attempts) {
    return new QuestionDraft(assignment.slot(), assignment.fragment(), null, reasons, attempts);
  }

  /** @return si la pregunta quedó fallida */
  public boolean failed() {
    return question == null;
  }
}
