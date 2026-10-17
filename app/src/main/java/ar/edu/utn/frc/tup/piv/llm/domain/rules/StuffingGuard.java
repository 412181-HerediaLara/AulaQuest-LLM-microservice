package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AnswerTerms;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Defensa contra el relleno de palabras clave: un chat con muy pocas palabras
 * distintas o con una palabra dominante no puede sacar el puntaje máximo.
 */
public final class StuffingGuard {

  /** Palabras de contenido mínimas para poder juzgar el relleno. */
  private static final int MIN_WORDS = 30;

  /** Proporción mínima de palabras distintas de un chat natural. */
  private static final double MIN_DIVERSITY = 0.35;

  /** Proporción máxima que puede ocupar una sola palabra. */
  private static final double MAX_SINGLE_SHARE = 0.3;

  private StuffingGuard() { }

  /**
   * Indica si el chat parece rellenado con palabras clave.
   *
   * @param chat evidencia del intento
   * @return true si hay poca diversidad o una palabra domina
   */
  public static boolean isStuffed(ChatEvidence chat) {
    List<String> words =
        chat.studentTexts().stream().flatMap(text -> AnswerTerms.contentWords(text).stream()).toList();
    if (words.size() < MIN_WORDS) {
      return false;
    }
    Map<String, Integer> counts = new HashMap<>();
    words.forEach(word -> counts.merge(word, 1, Integer::sum));
    int top = counts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
    boolean lowDiversity = (double) counts.size() / words.size() < MIN_DIVERSITY;
    return lowDiversity || (double) top / words.size() > MAX_SINGLE_SHARE;
  }
}
