package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.AnswerTerms;
import ar.edu.utn.frc.tup.piv.llm.domain.openanswer.EditDistance;
import ar.edu.utn.frc.tup.piv.llm.domain.rules.Measurement.NotMeasurable;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Reglas de calidad de la consulta: qué tan bien armado está el mensaje. */
final class QueryRules {

  /** Proporción de turnos con contexto técnico desde la que rinde al máximo. */
  private static final double CONTEXT_FULL_AT = 0.5;

  /** Proporción de preguntas concretas desde la que rinde al máximo. */
  private static final double CLARITY_FULL_AT = 0.6;

  /** Proporción de mensajes ordenados desde la que rinde al máximo. */
  private static final double STRUCTURE_FULL_AT = 0.3;

  /** Proporción de términos cubiertos desde la que rinde al máximo. */
  private static final double VOCABULARY_FULL_AT = 0.5;

  /** Typos que se admiten al buscar un término de la materia. */
  private static final int TERM_TYPO_CAP = 1;

  private QueryRules() { }

  /**
   * Aporta contexto técnico: código, error o línea.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement technicalContext(ChatEvidence chat, RuleParams params) {
    var texts = chat.studentTexts();
    long hits =
        Scoring.count(texts, text -> TextSignals.hasCode(text) || TextSignals.hasErrorReference(text));
    return Scoring.goodPractice("codigo_o_error_citado", hits, texts.size(), CONTEXT_FULL_AT);
  }

  /**
   * Hace preguntas concretas.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement clarity(ChatEvidence chat, RuleParams params) {
    var texts = chat.studentTexts();
    long hits = Scoring.count(texts, TextSignals::isConcreteQuestion);
    return Scoring.goodPractice("pregunta_concreta", hits, texts.size(), CLARITY_FULL_AT);
  }

  /**
   * Escribe mensajes ordenados.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente; no se usan
   * @return la medición
   */
  static Measurement structure(ChatEvidence chat, RuleParams params) {
    var texts = chat.studentTexts();
    long hits = Scoring.count(texts, TextSignals::isStructured);
    return Scoring.goodPractice("mensaje_ordenado", hits, texts.size(), STRUCTURE_FULL_AT);
  }

  /**
   * Usa los términos de la materia que cargó el docente. Cuenta términos
   * distintos, no repeticiones, para que repetir uno no sume.
   *
   * @param chat evidencia del intento
   * @param params parámetros del docente, con la lista de términos
   * @return la medición, o no medible si no hay lista
   */
  static Measurement domainVocabulary(ChatEvidence chat, RuleParams params) {
    List<String> terms =
        params.domainTerms().stream()
            .flatMap(term -> AnswerTerms.contentWords(term).stream())
            .distinct()
            .toList();
    if (terms.isEmpty()) {
      return new NotMeasurable("el docente no cargó términos de la materia");
    }
    Set<String> used =
        chat.studentTexts().stream()
            .flatMap(text -> AnswerTerms.contentWords(text).stream())
            .collect(Collectors.toSet());
    long covered = terms.stream().filter(term -> mentions(used, term)).count();
    return Scoring.goodPractice("terminos_de_la_materia", covered, terms.size(), VOCABULARY_FULL_AT);
  }

  private static boolean mentions(Set<String> used, String term) {
    int allowed = EditDistance.allowedFor(term, TERM_TYPO_CAP);
    return used.stream().anyMatch(word -> EditDistance.between(word, term) <= allowed);
  }
}
