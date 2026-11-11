package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/**
 * Detecta el idioma de un texto entre español, inglés y portugués contando
 * sus palabras vacías: gana el idioma con más, sin empate y con al menos
 * {@link #MIN_SIGNAL}. Sin dependencias ni modelos.
 */
public final class LanguageDetector {

  /** Palabras vacías que necesita un texto para decidir su idioma. */
  public static final int MIN_SIGNAL = 2;

  /** Idioma cuando ningún texto da señal: el del curso por defecto. */
  public static final TermLanguage DEFAULT = TermLanguage.ES;

  private LanguageDetector() { }

  /** @param text texto original, posiblemente null
   * @return su idioma; vacío si no alcanza la señal o hay empate */
  public static Optional<TermLanguage> detect(String text) {
    Map<TermLanguage, Integer> hits = new EnumMap<>(TermLanguage.class);
    for (String word : AnswerTerms.words(text)) {
      for (TermLanguage language : TermLanguage.values()) {
        if (language.isStopword(word)) {
          hits.merge(language, 1, Integer::sum);
        }
      }
    }
    TermLanguage best = null;
    int bestHits = 0;
    boolean tie = false;
    for (Map.Entry<TermLanguage, Integer> entry : hits.entrySet()) {
      if (entry.getValue() > bestHits) {
        best = entry.getKey();
        bestHits = entry.getValue();
        tie = false;
      } else if (entry.getValue() == bestHits) {
        tie = true;
      }
    }
    return bestHits < MIN_SIGNAL || tie ? Optional.empty() : Optional.of(best);
  }

  // El enunciado, la respuesta modelo y el material se leen juntos: son los
  // textos más largos de la pregunta. Sin señal, español.
  /** @param statement enunciado, posiblemente null
   * @param referenceAnswer respuesta modelo, posiblemente null
   * @param fragments material de referencia
   * @return el idioma de la pregunta */
  public static TermLanguage forQuestion(
      String statement, String referenceAnswer, Iterable<String> fragments) {
    StringBuilder all = new StringBuilder();
    append(all, statement);
    append(all, referenceAnswer);
    for (String fragment : fragments) {
      append(all, fragment);
    }
    return detect(all.toString()).orElse(DEFAULT);
  }

  // Una respuesta corta o una lista de términos no dice su idioma: entonces
  // vale el de la pregunta.
  /** @param answer respuesta del alumno, posiblemente null
   * @param questionLanguage idioma de la pregunta
   * @return el idioma de la respuesta */
  public static TermLanguage forAnswer(String answer, TermLanguage questionLanguage) {
    return detect(answer).orElse(questionLanguage);
  }

  private static void append(StringBuilder all, String text) {
    if (text != null) {
      all.append(text).append(' ');
    }
  }
}
