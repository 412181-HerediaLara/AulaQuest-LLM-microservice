package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.Objects;

/**
 * Contenido manual modificado por el docente para una pregunta del borrador.
 * No altera el tipo, la dificultad ni el fragmento fuente original.
 *
 * @param statement nuevo enunciado propuesto por el docente
 * @param answer nueva respuesta u opciones estructuradas
 */
public record QuestionEdit(String statement, QuestionAnswer answer) {

  /**
   * Valida invariantes defensivas en la edición de la pregunta.
   */
  public QuestionEdit {
    Objects.requireNonNull(statement, "El enunciado no puede ser nulo");
    if (statement.isBlank()) {
      throw new IllegalArgumentException("El enunciado no puede estar vacío");
    }
    Objects.requireNonNull(answer, "La respuesta no puede ser nula");
  }
}
