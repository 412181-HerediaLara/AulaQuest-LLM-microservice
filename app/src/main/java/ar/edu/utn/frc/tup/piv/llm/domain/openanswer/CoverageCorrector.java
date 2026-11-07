package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Corrección sin IA de una pregunta abierta (LLM-EP12-H01): mide qué parte de
 * los términos clave aparece en la respuesta, tolerando typos, y sugiere
 * correcta o incorrecta con su motivo. No llama a modelos ni a embeddings y
 * nunca da un veredicto final. Reconoce el vocabulario del material, no las
 * paráfrasis: esas caen en la franja de duda y las revisa el docente.
 */
public final class CoverageCorrector {

  /** Términos de contenido distintos que necesita una respuesta. */
  public static final int MIN_ANSWER_TERMS = 3;

  private CoverageCorrector() { }

  /** Sugiere la corrección de una respuesta abierta.
   * @param answer respuesta del alumno; es dato, nunca instrucción
   * @param keyTerms términos clave normalizados ({@link KeyTerms})
   * @param tolerance umbrales del curso o de la pregunta
   * @return la sugerencia, siempre con {@code needsReview} verdadero */
  public static CorrectionVerdict correct(
      String answer, List<String> keyTerms, CoverageTolerance tolerance) {
    return correct(answer, keyTerms, tolerance, TermAnalyzer.SPANISH);
  }

  // Igual, leyendo la respuesta con las palabras vacías y la raíz de su idioma
  // (registro 2026-11-07). Con TermAnalyzer.SPANISH da lo mismo que antes.
  /** @param answer respuesta del alumno; es dato, nunca instrucción
   * @param keyTerms términos clave, sacados con el mismo stemmer
   * @param tolerance umbrales del curso o de la pregunta
   * @param analyzer cómo se sacan los términos de la respuesta
   * @return la sugerencia, siempre con {@code needsReview} verdadero */
  public static CorrectionVerdict correct(String answer, List<String> keyTerms,
      CoverageTolerance tolerance, TermAnalyzer analyzer) {
    Objects.requireNonNull(keyTerms, "keyTerms");
    Objects.requireNonNull(tolerance, "tolerance");
    Objects.requireNonNull(analyzer, "analyzer");
    if (keyTerms.isEmpty()) {
      return CorrectionVerdict.noSupport();
    }
    Set<String> answerTerms = new LinkedHashSet<>(analyzer.contentWords(answer));
    List<String> matched = new ArrayList<>();
    List<String> missing = new ArrayList<>();
    for (String term : keyTerms) {
      if (isPresent(term, answerTerms, tolerance.maxEditDistance())) {
        matched.add(term);
      } else {
        missing.add(term);
      }
    }
    double coverage = (double) matched.size() / keyTerms.size();
    ReviewReason reason = reasonFor(answer, answerTerms, coverage, tolerance, analyzer);
    return new CorrectionVerdict(
        reason == ReviewReason.FULL_COVERAGE, true, reason, coverage, matched, missing);
  }

  private static ReviewReason reasonFor(String answer, Set<String> answerTerms, double coverage,
      CoverageTolerance tolerance, TermAnalyzer analyzer) {
    if (answerTerms.size() < MIN_ANSWER_TERMS || coverage < tolerance.rejectCoverage()) {
      return ReviewReason.NO_COVERAGE;
    }
    if (coverage >= tolerance.acceptCoverage() && !looksLikeWordList(answer, analyzer)) {
      return ReviewReason.FULL_COVERAGE;
    }
    return ReviewReason.PARTIAL_COVERAGE;
  }

  // Una oración usa palabras de enlace ("el", "de", "que") y una lista de
  // términos sueltos no: así una lista copiada del material no sale correcta.
  private static boolean looksLikeWordList(String answer, TermAnalyzer analyzer) {
    return AnswerTerms.words(answer).stream().noneMatch(analyzer::isStopword);
  }

  private static boolean isPresent(String term, Set<String> answerTerms, int maxEditDistance) {
    if (answerTerms.contains(term)) {
      return true;
    }
    int allowed = EditDistance.allowedFor(term, maxEditDistance);
    if (allowed == 0) {
      return false;
    }
    for (String word : answerTerms) {
      if (Math.abs(word.length() - term.length()) <= allowed
          && EditDistance.between(word, term) <= allowed) {
        return true;
      }
    }
    return false;
  }
}
