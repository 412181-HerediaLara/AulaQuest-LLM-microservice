package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Límites del generador teórico, todos configurables (`llm.generator.*`).
 * Los valores por defecto son las constantes de este registro.
 *
 * @param request límites del pedido del docente
 * @param question límites de cada pregunta generada
 */
public record GeneratorLimits(RequestLimits request, QuestionLimits question) {

  /** Cantidad máxima de preguntas por pedido. */
  public static final int DEFAULT_MAX_QUESTIONS = 30;
  /** Cantidad máxima de documentos por pedido. */
  public static final int DEFAULT_MAX_DOCUMENTS = 5;
  /** Largo máximo del tema de foco. */
  public static final int DEFAULT_MAX_FOCUS_TOPIC_CHARS = 200;
  /** Largo máximo de las indicaciones libres. */
  public static final int DEFAULT_MAX_INSTRUCTIONS_CHARS = 1000;
  /** Largo mínimo del enunciado. */
  public static final int DEFAULT_STATEMENT_MIN_CHARS = 10;
  /** Largo máximo del enunciado. */
  public static final int DEFAULT_STATEMENT_MAX_CHARS = 500;
  /** Cantidad de opciones de una pregunta de opción múltiple. */
  public static final int DEFAULT_CHOICE_OPTIONS = 4;
  /** Largo máximo de cada opción. */
  public static final int DEFAULT_OPTION_MAX_CHARS = 200;
  /** Largo máximo de la respuesta de una palabra. */
  public static final int DEFAULT_SINGLE_WORD_MAX_CHARS = 40;
  /** Largo mínimo de la respuesta guía de desarrollo. */
  public static final int DEFAULT_ESSAY_ANSWER_MIN_CHARS = 20;
  /** Largo máximo de la respuesta guía de desarrollo. */
  public static final int DEFAULT_ESSAY_ANSWER_MAX_CHARS = 1000;

  /** Mínimo de opciones que admite una pregunta de opción múltiple. */
  private static final int MIN_CHOICE_OPTIONS = 2;

  /** Exige que ambos grupos de límites estén presentes. */
  public GeneratorLimits {
    if (request == null || question == null) {
      throw new IllegalArgumentException("Los límites son obligatorios");
    }
  }

  /**
   * Límites del pedido.
   *
   * @param maxQuestions máximo de preguntas
   * @param maxDocuments máximo de documentos
   * @param maxFocusTopicChars largo máximo del tema de foco
   * @param maxInstructionsChars largo máximo de las indicaciones
   */
  public record RequestLimits(
      int maxQuestions,
      int maxDocuments,
      int maxFocusTopicChars,
      int maxInstructionsChars) {

    /** Exige valores positivos. */
    public RequestLimits {
      requirePositive(maxQuestions, "maxQuestions");
      requirePositive(maxDocuments, "maxDocuments");
      requirePositive(maxFocusTopicChars, "maxFocusTopicChars");
      requirePositive(maxInstructionsChars, "maxInstructionsChars");
    }
  }

  /**
   * Rango de largo de un texto, en caracteres.
   *
   * @param min largo mínimo
   * @param max largo máximo
   */
  public record LengthRange(int min, int max) {

    /** Exige un mínimo positivo que no supere al máximo. */
    public LengthRange {
      requirePositive(min, "min");
      if (min > max) {
        throw new IllegalArgumentException("Un mínimo supera a su máximo");
      }
    }
  }

  /** Límites de una pregunta generada.
   * @param statement largo del enunciado
   * @param essayAnswer largo de la respuesta guía de desarrollo
   * @param choiceOptions cantidad exacta de opciones de la múltiple
   * @param optionMaxChars largo máximo de una opción
   * @param singleWordMaxChars largo máximo de la respuesta de una palabra */
  public record QuestionLimits(
      LengthRange statement,
      LengthRange essayAnswer,
      int choiceOptions,
      int optionMaxChars,
      int singleWordMaxChars) {

    /** Exige al menos dos opciones y largos positivos. */
    public QuestionLimits {
      requirePositive(optionMaxChars, "optionMaxChars");
      requirePositive(singleWordMaxChars, "singleWordMaxChars");
      if (choiceOptions < MIN_CHOICE_OPTIONS) {
        throw new IllegalArgumentException("choiceOptions debe ser al menos 2");
      }
    }
  }

  /** @return límites con los valores por defecto */
  public static GeneratorLimits defaults() {
    return new GeneratorLimits(
        new RequestLimits(
            DEFAULT_MAX_QUESTIONS,
            DEFAULT_MAX_DOCUMENTS,
            DEFAULT_MAX_FOCUS_TOPIC_CHARS,
            DEFAULT_MAX_INSTRUCTIONS_CHARS),
        new QuestionLimits(
            new LengthRange(DEFAULT_STATEMENT_MIN_CHARS, DEFAULT_STATEMENT_MAX_CHARS),
            new LengthRange(DEFAULT_ESSAY_ANSWER_MIN_CHARS, DEFAULT_ESSAY_ANSWER_MAX_CHARS),
            DEFAULT_CHOICE_OPTIONS,
            DEFAULT_OPTION_MAX_CHARS,
            DEFAULT_SINGLE_WORD_MAX_CHARS));
  }

  private static void requirePositive(int value, String name) {
    if (value <= 0) {
      throw new IllegalArgumentException(name + " debe ser mayor que cero");
    }
  }
}
