package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.List;

/**
 * Contenido propio de cada tipo de pregunta. Sumar un tipo es agregar una
 * variante y su valor en {@link QuestionType}; las demás no cambian.
 */
public sealed interface QuestionAnswer {

  /** @return tipo de pregunta de este contenido */
  QuestionType type();

  /**
   * Opción múltiple con una sola opción correcta.
   *
   * @param options opciones, todas distintas
   * @param correctIndex posición (desde 0) de la opción correcta
   */
  record Choice(List<String> options, int correctIndex) implements QuestionAnswer {

    /** Copia defensiva de las opciones. */
    public Choice {
      options = List.copyOf(options);
    }

    @Override
    public QuestionType type() {
      return QuestionType.MULTIPLE_CHOICE;
    }
  }

  /**
   * Verdadero o falso.
   *
   * @param correct si la afirmación es verdadera
   */
  record TrueFalse(boolean correct) implements QuestionAnswer {
    @Override
    public QuestionType type() {
      return QuestionType.TRUE_FALSE;
    }
  }

  /**
   * Respuesta de una sola palabra.
   *
   * @param key clave única de respuesta
   */
  record SingleWord(String key) implements QuestionAnswer {
    @Override
    public QuestionType type() {
      return QuestionType.SHORT_ANSWER;
    }
  }

  /**
   * Desarrollo: respuesta guía que corrige el docente.
   *
   * @param expectedAnswer respuesta esperada como guía
   */
  record Essay(String expectedAnswer) implements QuestionAnswer {
    @Override
    public QuestionType type() {
      return QuestionType.OPEN_ANSWER;
    }
  }
}
