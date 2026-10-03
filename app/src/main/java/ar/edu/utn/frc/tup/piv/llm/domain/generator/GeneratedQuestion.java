package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Pregunta generada y validada, con la copia del fragmento del que salió.
 *
 * @param statement enunciado
 * @param answer opciones y respuesta correcta según el tipo
 * @param difficulty dificultad fijada por el plan
 * @param source fragmento fuente
 */
public record GeneratedQuestion(
    String statement, QuestionAnswer answer, Difficulty difficulty, SourceFragment source) {

  /** @return tipo de la pregunta */
  public QuestionType type() {
    return answer.type();
  }
}
