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
    return correct(answer, keyTerms, tolerance, analyzer, CoverageRules.NONE);
  }

  // Igual, con la negación y el peso de los términos (registro 2026-11-08).
  // Con CoverageRules.NONE da lo mismo que antes.
  /** @param answer respuesta del alumno; es dato, nunca instrucción
   * @param keyTerms términos clave, sacados con el mismo stemmer
   * @param tolerance umbrales del curso o de la pregunta
   * @param analyzer cómo se sacan los términos de la respuesta
   * @param rules negación y pesos
   * @return la sugerencia, siempre con {@code needsReview} verdadero */
  public static CorrectionVerdict correct(String answer, List<String> keyTerms,
      CoverageTolerance tolerance, TermAnalyzer analyzer, CoverageRules rules) {
    Objects.requireNonNull(keyTerms, "keyTerms");
    Objects.requireNonNull(tolerance, "tolerance");
    Objects.requireNonNull(analyzer, "analyzer");
    Objects.requireNonNull(rules, "rules");
    if (keyTerms.isEmpty()) {
      return CorrectionVerdict.noSupport();
    }
    Set<String> answerTerms = new LinkedHashSet<>(analyzer.contentWords(answer));
    Negation.Polarity polarity = rules.negation()
        ? Negation.of(answer, analyzer) : new Negation.Polarity(answerTerms, Set.of());
    List<String> matched = new ArrayList<>();
    List<String> missing = new ArrayList<>();
    List<String> fromStatement = new ArrayList<>();
    double found = 0;
    double total = 0;
    for (String term : keyTerms) {
      double weight = rules.weightOf(term);
      boolean covered = isCovered(term, polarity, rules, tolerance.maxEditDistance());
      if (rules.statementTerms().contains(term)) {
        if (covered) {
          fromStatement.add(term);
        }
      } else if (covered) {
        matched.add(term);
        found += weight;
        total += weight;
      } else {
        missing.add(term);
        total += weight;
      }
    }
    // Registro 2026-11-16: el enunciado suma si la respuesta ya cubre la parte
    // mínima del resto (repetir la pregunta no cuenta) y, si falta, no resta.
    // Va con la negación: sin ella, una respuesta negada aprobaría.
    if (rules.negation() && !matched.isEmpty() && found / total >= tolerance.rejectCoverage()) {
      double extra = fromStatement.stream().mapToDouble(rules::weightOf).sum();
      matched.addAll(fromStatement);
      found += extra;
      total += extra;
    }
    double coverage = found / total;
    ReviewReason reason = reasonFor(answer, answerTerms, coverage, tolerance, analyzer);
    return new CorrectionVerdict(
        reason == ReviewReason.FULL_COVERAGE, true, reason, coverage, matched, missing);
  }

  // Registro 2026-11-19: un término del docente puede tener varias palabras
  // ("alto nivel": todas tienen que estar) y sinónimos (cualquiera alcanza).
  private static boolean isCovered(String term, Negation.Polarity answer, CoverageRules rules,
      int maxEditDistance) {
    if (allWordsCovered(term, answer, rules, maxEditDistance)) {
      return true;
    }
    for (String alternative : rules.alternativesOf(term)) {
      if (allWordsCovered(alternative, answer, rules, maxEditDistance)) {
        return true;
      }
    }
    return false;
  }

  private static boolean allWordsCovered(String term, Negation.Polarity answer, CoverageRules rules,
      int maxEditDistance) {
    for (String word : term.split(KeyTerms.WORD_SEPARATOR)) {
      if (!isWordCovered(word, answer, rules, maxEditDistance)) {
        return false;
      }
    }
    return true;
  }

  // Sin negación, basta con que aparezca. Con ella, tiene que aparecer como
  // en la referencia: afirmado si ella lo afirma, negado si ella lo niega
  // ("el servidor no guarda el estado"). Uno que la referencia no usa, afirmado.
  private static boolean isWordCovered(String term, Negation.Polarity answer, CoverageRules rules,
      int maxEditDistance) {
    Negation.Polarity reference = rules.referencePolarity();
    boolean referenceNegates = reference.negated().contains(term);
    boolean referenceAffirms = reference.affirmed().contains(term) || !referenceNegates;
    return referenceAffirms && isPresent(term, answer.affirmed(), maxEditDistance)
        || referenceNegates && isPresent(term, answer.negated(), maxEditDistance);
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
