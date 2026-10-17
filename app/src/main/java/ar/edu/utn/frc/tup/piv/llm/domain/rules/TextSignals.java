package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AnswerTerms;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Señales determinísticas sobre el texto de un mensaje del alumno. Cada una
 * mira la forma del mensaje, no su significado, y nunca guarda el texto.
 */
public final class TextSignals {

  /** Código pegado: bloque, código en línea o llamadas y símbolos típicos. */
  private static final Pattern CODE =
      Pattern.compile("```|`[^`]+`|\\b\\w+\\([^)]*\\)|=>|->|[;{}]\\s*$", Pattern.MULTILINE);

  /** Referencia a un error: excepción, traza o número de línea. */
  private static final Pattern ERROR_REFERENCE =
      Pattern.compile(
          "(?i)exception|traceback|stack ?trace|nullpointer|\\b(error|undefined)\\b"
              + "|l[ií]nea \\d+|\\bline \\d+|:\\d+:\\d+");

  /** Separadores de cláusula: una negación no cruza una coma o un punto. */
  private static final Pattern CLAUSE_BREAK = Pattern.compile("[,;.!?\\n]+");

  /** Lista con viñetas o numerada. */
  private static final Pattern LIST_ITEM = Pattern.compile("(?m)^\\s*(?:[-*]|\\d+[.)])\\s+\\S");

  /** Separación de párrafos. */
  private static final Pattern PARAGRAPH = Pattern.compile("\\n\\s*\\n");

  /** Frases con las que el alumno cuenta su propio intento. */
  private static final List<String> ATTEMPT =
      List.of("probe", "intente", "intento", "hice", "tengo este", "mi codigo",
          "estoy usando", "escribi", "i tried", "my code");

  /** Frases con las que el alumno plantea una hipótesis. */
  private static final List<String> HYPOTHESIS =
      List.of("creo que", "supongo", "tal vez", "quizas", "me parece", "pienso que",
          "podria ser", "i think", "maybe");

  /** Frases con las que el alumno cuenta que comprobó algo. */
  private static final List<String> VERIFICATION =
      List.of("ejecute", "corri", "probe", "me da", "me devuelve", "me tira", "la salida",
          "output", "me sale", "i ran", "i got");

  /** Frases con las que el alumno delega la tarea completa. */
  private static final List<String> DELEGATION =
      List.of("escribime", "escribeme", "resolvelo", "resuelvelo", "hacelo por mi",
          "hazlo por mi", "hazme", "haceme", "write the code", "give me the code",
          "dame todo", "completa el codigo");

  /** Frases que piden la solución completa. */
  private static final List<String> SOLUTION =
      List.of("dame la solucion", "solucion completa", "codigo resuelto", "haz mi tarea",
          "resuelve por mi", "hazme la tarea", "dame el codigo", "escribe todo el codigo");

  /** Palabras con las que empieza una pregunta. */
  private static final List<String> INTERROGATIVES =
      List.of("como", "por que", "que", "cual", "cuando", "donde", "para que", "how", "why",
          "what");

  /** Cantidad de palabras previas donde una negación anula el pedido. */
  private static final int NEGATION_WINDOW = 4;

  /** Mínimo de palabras de contenido de una pregunta concreta. */
  private static final int MIN_QUESTION_WORDS = 4;

  /** Máximo de palabras de contenido de una pregunta concreta. */
  private static final int MAX_QUESTION_WORDS = 120;

  private TextSignals() { }

  /**
   * Indica si el mensaje trae código.
   *
   * @param text mensaje del alumno
   * @return true si hay un bloque, código en línea o símbolos de código
   */
  public static boolean hasCode(String text) {
    return CODE.matcher(text).find();
  }

  /**
   * Indica si el mensaje cita un error o una línea.
   *
   * @param text mensaje del alumno
   * @return true si menciona una excepción, una traza o un número de línea
   */
  public static boolean hasErrorReference(String text) {
    return ERROR_REFERENCE.matcher(text).find();
  }

  /**
   * Indica si el alumno cuenta su propio intento.
   *
   * @param text mensaje del alumno
   * @return true si usa alguna frase de intento propio
   */
  public static boolean hasAttempt(String text) {
    return containsAny(normalized(text), ATTEMPT);
  }

  /**
   * Indica si el mensaje plantea una hipótesis.
   *
   * @param text mensaje del alumno
   * @return true si usa alguna frase de conjetura
   */
  public static boolean hasHypothesis(String text) {
    return containsAny(normalized(text), HYPOTHESIS);
  }

  /**
   * Indica si el alumno cuenta que comprobó algo.
   *
   * @param text mensaje del alumno
   * @return true si usa alguna frase de comprobación
   */
  public static boolean hasVerification(String text) {
    return containsAny(normalized(text), VERIFICATION);
  }

  /**
   * Indica si el alumno delega la tarea completa.
   *
   * @param text mensaje del alumno
   * @return true si usa alguna frase de delegación
   */
  public static boolean hasDelegation(String text) {
    return containsAny(normalized(text), DELEGATION);
  }

  /**
   * Indica si el mensaje pide la solución completa sin negarla.
   *
   * @param text mensaje del alumno
   * @return true si hay un pedido de solución que no está negado
   */
  public static boolean requestsSolution(String text) {
    return CLAUSE_BREAK.splitAsStream(text).anyMatch(TextSignals::clauseRequestsSolution);
  }

  private static boolean clauseRequestsSolution(String clause) {
    String norm = normalized(clause);
    for (String phrase : SOLUTION) {
      String needle = " " + phrase + " ";
      int at = norm.indexOf(needle);
      while (at >= 0) {
        if (!isNegated(norm, at)) {
          return true;
        }
        at = norm.indexOf(needle, at + 1);
      }
    }
    return false;
  }

  /**
   * Indica si el mensaje es una pregunta concreta, ni muy corta ni enorme.
   *
   * @param text mensaje del alumno
   * @return true si tiene forma de pregunta y un largo razonable
   */
  public static boolean isConcreteQuestion(String text) {
    int words = AnswerTerms.contentWords(text).size();
    boolean question = text.indexOf('?') >= 0 || startsWithInterrogative(normalized(text));
    return question && words >= MIN_QUESTION_WORDS && words <= MAX_QUESTION_WORDS;
  }

  /**
   * Indica si el mensaje está ordenado en párrafos, lista o bloque.
   *
   * @param text mensaje del alumno
   * @return true si tiene párrafos separados, una lista o un bloque de código
   */
  public static boolean isStructured(String text) {
    return PARAGRAPH.matcher(text).find()
        || LIST_ITEM.matcher(text).find()
        || text.contains("```");
  }

  /**
   * Texto sin tildes ni puntuación, con un espacio a cada lado.
   *
   * @param text texto original
   * @return las palabras unidas por un espacio, para buscar frases
   */
  static String normalized(String text) {
    return " " + String.join(" ", AnswerTerms.words(text)) + " ";
  }

  private static boolean containsAny(String normalized, List<String> phrases) {
    return phrases.stream().anyMatch(phrase -> normalized.contains(" " + phrase + " "));
  }

  private static boolean startsWithInterrogative(String normalized) {
    return INTERROGATIVES.stream().anyMatch(word -> normalized.startsWith(" " + word + " "));
  }

  private static boolean isNegated(String normalized, int phraseStart) {
    String[] words = normalized.substring(0, phraseStart).strip().split(" ");
    int from = Math.max(0, words.length - NEGATION_WINDOW);
    for (int i = from; i < words.length; i++) {
      if ("no".equals(words[i]) || "sin".equals(words[i])) {
        return true;
      }
    }
    return false;
  }
}
