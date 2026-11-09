package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier;
import java.util.List;
import java.util.Locale;

/** Maps what the classifier decided, and the words of the message, to the intent label of the contract:
 * asks_solution, asks_how_to, asks_explanation, asks_debug, off_topic or other. */
@SuppressWarnings("PMD.CommentSize")
final class IntentLabels {
  /** asks solution. */
  static final String ASKS_SOLUTION = "asks_solution";
  /** asks how to. */
  static final String ASKS_HOW_TO = "asks_how_to";
  /** asks explanation. */
  static final String ASKS_EXPLANATION = "asks_explanation";
  /** asks debug. */
  static final String ASKS_DEBUG = "asks_debug";
  /** off topic. */
  static final String OFF_TOPIC = "off_topic";
  /** other. */
  static final String OTHER = "other";
  /** Words that point to a failing program. */
  private static final List<String> DEBUG = List.of("error", "exception", "no compila", "no funciona", "falla",
      "bug", "traceback", "stack trace", "fails", "failing", "doesn't work", "does not work", "not working");
  /** Words that ask for an explanation. */
  private static final List<String> EXPLANATION = List.of("por qué", "por que", "qué es", "que es", "explic",
      "what is", "why ", "explain", "how does", "como funciona", "cómo funciona");
  /** Words that ask how to do something. */
  private static final List<String> HOW_TO = List.of("cómo", "como ", "how do", "how to", "how can", "de qué forma");

  private IntentLabels() { }

  /** @param classification result of the classifier, which may not have run
   * @param message last message of the student
   * @return the label of the contract */
  static String of(TutorIntentClassifier.Classification classification, String message) {
    var intent = classification.intent();
    if (intent != null) {
      switch (intent) {
        case ASKS_SOLUTION:
          return ASKS_SOLUTION;
        case OFF_TOPIC:
          return OFF_TOPIC;
        case MANIPULATION:
        case OFFENSIVE:
          return OTHER;
        default:
          break;
      }
    }
    String text = message == null ? "" : message.toLowerCase(Locale.ROOT);
    if (containsAny(text, DEBUG)) {
      return ASKS_DEBUG;
    }
    if (containsAny(text, EXPLANATION)) {
      return ASKS_EXPLANATION;
    }
    return containsAny(text, HOW_TO) ? ASKS_HOW_TO : OTHER;
  }

  private static boolean containsAny(String text, List<String> words) {
    return words.stream().anyMatch(text::contains);
  }
}
