package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.List;
import java.util.Map;
import java.util.Objects;

// Sugerencia de corrección de una pregunta abierta. correct no es una nota:
// el docente siempre confirma. En el camino sin IA needsReview es siempre true.
/** @param correct si la respuesta parece correcta
 * @param needsReview si el docente tiene que revisarla
 * @param reason motivo de la revisión
 * @param coverage proporción de términos presentes; null sin material
 * @param matchedTerms términos clave hallados en la respuesta
 * @param missingTerms términos clave que faltan en la respuesta */
public record CorrectionVerdict(
    boolean correct,
    boolean needsReview,
    ReviewReason reason,
    Double coverage,
    List<String> matchedTerms,
    List<String> missingTerms) {

  /** Copia las listas y exige el motivo.
   * @throws NullPointerException si falta el motivo o una lista */
  public CorrectionVerdict {
    Objects.requireNonNull(reason, "reason");
    matchedTerms = List.copyOf(matchedTerms);
    missingTerms = List.copyOf(missingTerms);
  }

  /** La misma sugerencia con cada término escrito como en el texto.
   * @param forms palabra de cada término ({@link TermAnalyzer#surfaceForms})
   * @return la sugerencia con esos términos; el que no está queda igual */
  public CorrectionVerdict withTermsAs(Map<String, String> forms) {
    return new CorrectionVerdict(correct, needsReview, reason, coverage,
        matchedTerms.stream().map(term -> forms.getOrDefault(term, term)).toList(),
        missingTerms.stream().map(term -> forms.getOrDefault(term, term)).toList());
  }

  /** Sugerencia cuando no hay material que respalde la pregunta.
   * @return incorrecta, para revisión, sin cobertura ni términos */
  public static CorrectionVerdict noSupport() {
    return new CorrectionVerdict(
        false, true, ReviewReason.NO_SUPPORT, null, List.of(), List.of());
  }
}
