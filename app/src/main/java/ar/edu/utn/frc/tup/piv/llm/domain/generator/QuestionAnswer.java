package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.math.BigDecimal;
import java.util.List;

/**
 * Contenido propio de cada tipo de pregunta. Sumar un tipo es agregar una
 * variante y su valor en {@link QuestionType}; las demás no cambian.
 */
public sealed interface QuestionAnswer {

  /** @return tipo de pregunta de este contenido */
  QuestionType type();

  /**
   * Opción múltiple con una o varias opciones correctas.
   *
   * @param options opciones, todas distintas
   * @param correctIndexes posiciones (desde 0) de las correctas, ordenadas
   */
  record Choice(List<String> options, List<Integer> correctIndexes) implements QuestionAnswer {

    /** Copia defensiva, con las correctas en orden. */
    public Choice {
      options = List.copyOf(options);
      correctIndexes = sorted(correctIndexes);
    }

    /**
     * Opción múltiple con una sola correcta.
     *
     * @param optionsParam opciones, todas distintas
     * @param correctIndexParam posición (desde 0) de la correcta
     */
    public Choice(List<String> optionsParam, int correctIndexParam) {
      this(optionsParam, List.of(correctIndexParam));
    }

    /**
     * Primera correcta: la única, salvo en una pregunta con varias.
     *
     * @return su posición, o -1 si no hay
     */
    public int correctIndex() {
      return correctIndexes.isEmpty() ? -1 : correctIndexes.get(0);
    }

    /**
     * Si tiene más de una opción correcta.
     *
     * @return true si tiene varias
     */
    public boolean hasSeveralCorrect() {
      return correctIndexes.size() > 1;
    }

    private static List<Integer> sorted(List<Integer> indexes) {
      return indexes.stream().sorted().toList();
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

  /**
   * Emparejar: los pares correctos, en el orden en que los propuso el modelo.
   *
   * @param pairs pares correctos; cada elemento izquierdo aparece una sola vez
   */
  record Matching(List<Pair> pairs) implements QuestionAnswer {

    /** Copia defensiva de los pares. */
    public Matching {
      pairs = List.copyOf(pairs);
    }

    @Override
    public QuestionType type() {
      return QuestionType.MATCHING;
    }
  }

  /**
   * Un par correcto de emparejar.
   *
   * @param left elemento del lado izquierdo, por ejemplo un concepto
   * @param right elemento del lado derecho, por ejemplo su definición
   */
  record Pair(String left, String right) { }

  /**
   * Ordenar: los elementos en el orden correcto. El orden en que se muestran
   * lo decide quien presenta la pregunta.
   *
   * @param orderedItems elementos en el orden correcto, sin repetidos
   */
  record Ordering(List<String> orderedItems) implements QuestionAnswer {

    /** Copia defensiva de los elementos. */
    public Ordering {
      orderedItems = List.copyOf(orderedItems);
    }

    @Override
    public QuestionType type() {
      return QuestionType.ORDERING;
    }
  }

  /**
   * Completar huecos: un texto con un marcador por hueco y las opciones de cada uno.
   *
   * @param text texto con un {@code ___} por hueco, en el orden de {@code gaps}
   * @param gaps opciones y opción correcta de cada hueco
   */
  record MissingWord(String text, List<Gap> gaps) implements QuestionAnswer {

    /** Copia defensiva de los huecos. */
    public MissingWord {
      gaps = List.copyOf(gaps);
    }

    @Override
    public QuestionType type() {
      return QuestionType.MISSING_WORD;
    }
  }

  /**
   * Un hueco de completar.
   *
   * @param options opciones del hueco, todas distintas
   * @param correctIndex posición (desde 0) de la opción correcta
   */
  record Gap(List<String> options, int correctIndex) {

    /** Copia defensiva de las opciones. */
    public Gap {
      options = List.copyOf(options);
    }
  }

  /**
   * Numérica: el valor esperado y el margen aceptado alrededor de él.
   *
   * @param expectedValue valor esperado
   * @param tolerance margen aceptado; 0 si el valor es exacto
   */
  record Numeric(BigDecimal expectedValue, BigDecimal tolerance) implements QuestionAnswer {
    @Override
    public QuestionType type() {
      return QuestionType.NUMERIC;
    }
  }

  /**
   * Cloze: un texto con un marcador por hueco; cada hueco tiene su tipo y puntaje.
   *
   * @param text texto con un {@code ___} por hueco, en el orden de {@code blanks}
   * @param blanks huecos con su respuesta y su puntaje
   */
  record Cloze(String text, List<Blank> blanks) implements QuestionAnswer {

    /** Copia defensiva de los huecos. */
    public Cloze {
      blanks = List.copyOf(blanks);
    }

    @Override
    public QuestionType type() {
      return QuestionType.CLOZE;
    }
  }

  /**
   * Un hueco de Cloze. Su tipo es el de su respuesta: opción múltiple, una
   * palabra o numérica.
   *
   * @param points puntaje del hueco
   * @param answer respuesta del hueco
   */
  record Blank(BigDecimal points, QuestionAnswer answer) {

    /** @return tipo del hueco */
    public QuestionType type() {
      return answer.type();
    }
  }
}
