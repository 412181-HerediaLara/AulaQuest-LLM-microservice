package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

// Cobertura del camino sin IA (llm.open-answer.coverage.*, registro 2026-11-08).
// - negation: un término negado ("no elimina la redundancia") no cuenta si la
//   respuesta modelo lo afirma; sin valor, apagado.
// - termWeights: con respuesta modelo, cada término pesa por su rareza en la
//   pregunta; sin valor, apagado.
// - lengthAdjusted: con respuesta modelo larga, la aceptación baja con la
//   cantidad de términos (registro 2026-11-19); sin valor, apagado.
// - longReferenceTerms: desde cuántos términos empiezan a bajar.
// - minLengthFactor: lo menos que se exige, en proporción de la aceptación.
/** @param negation si se mira la negación; sin valor, no
 * @param termWeights si los términos pesan por su rareza; sin valor, no
 * @param lengthAdjusted si los umbrales se ajustan al largo; sin valor, no
 * @param longReferenceTerms desde cuántos términos bajan los umbrales
 * @param minLengthFactor lo menos que se exige de la aceptación */
@ConfigurationProperties(prefix = "llm.open-answer.coverage")
public record OpenAnswerCoverageProperties(Boolean negation, Boolean termWeights,
    Boolean lengthAdjusted, Integer longReferenceTerms, Double minLengthFactor) {

  /** Términos desde los que bajan los umbrales cuando no se configura. */
  public static final int DEFAULT_LONG_REFERENCE_TERMS = 15;

  /** Proporción mínima de la aceptación cuando no se configura. */
  public static final double DEFAULT_MIN_LENGTH_FACTOR = 0.6;

  /** Un ajuste sin sentido frena el arranque nombrando la property. */
  @ConstructorBinding
  public OpenAnswerCoverageProperties {
    if (longReferenceTerms != null && longReferenceTerms < 1) {
      throw new IllegalArgumentException("llm.open-answer.coverage.long-reference-terms va desde 1");
    }
    if (minLengthFactor != null && (minLengthFactor <= 0 || minLengthFactor > 1)) {
      throw new IllegalArgumentException(
          "llm.open-answer.coverage.min-length-factor va de 0 (exclusivo) a 1");
    }
  }

  /** Sin el ajuste por largo, como antes del 2026-11-19.
   * @param withNegation si se mira la negación
   * @param weighted si los términos pesan por su rareza */
  public OpenAnswerCoverageProperties(Boolean withNegation, Boolean weighted) {
    this(withNegation, weighted, null, null, null);
  }

  /** @return si se mira la negación; solo con {@code true} explícito */
  public boolean negates() {
    return Boolean.TRUE.equals(negation);
  }

  /** @return si los términos pesan; solo con {@code true} explícito */
  public boolean weighs() {
    return Boolean.TRUE.equals(termWeights);
  }

  /** @return si los umbrales se ajustan al largo; solo con {@code true} explícito */
  public boolean adjustsToLength() {
    return Boolean.TRUE.equals(lengthAdjusted);
  }

  /** @return desde cuántos términos bajan los umbrales, o el de defecto */
  public int longReferenceTermsOrDefault() {
    return longReferenceTerms == null ? DEFAULT_LONG_REFERENCE_TERMS : longReferenceTerms;
  }

  /** @return la proporción mínima de la aceptación, o la de defecto */
  public double minLengthFactorOrDefault() {
    return minLengthFactor == null ? DEFAULT_MIN_LENGTH_FACTOR : minLengthFactor;
  }
}
