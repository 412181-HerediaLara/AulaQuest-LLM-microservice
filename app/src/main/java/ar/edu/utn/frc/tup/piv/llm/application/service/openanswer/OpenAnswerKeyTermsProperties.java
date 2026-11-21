package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

// Reglas de los términos clave del camino sin IA (llm.open-answer.key-terms.*,
// registro 2026-11-06). `//` y no Javadoc, como OpenAnswerMaterialProperties.
// - materialTermsWithReference: términos que suma el material cuando hay
//   respuesta modelo; sin valor, 0.
// - excludeStatementTerms: si las palabras del enunciado dejan de contar;
//   sin valor, true.
// - statementTermsWhenCovered: si el enunciado cuenta cuando la respuesta
//   cubre otro término (registro 2026-11-16); sin valor, true.
// - unlimitedReferenceTerms: la respuesta modelo aporta todos sus términos,
//   sin el tope de 15 (registro 2026-11-19); sin valor, true.
@ConfigurationProperties(prefix = "llm.open-answer.key-terms")
public record OpenAnswerKeyTermsProperties(
    Integer materialTermsWithReference,
    Boolean excludeStatementTerms,
    Boolean statementTermsWhenCovered,
    Boolean unlimitedReferenceTerms) {

  /** Términos del material con respuesta modelo cuando no se configura. */
  public static final int DEFAULT_MATERIAL_TERMS_WITH_REFERENCE = 0;

  /** No acepta un tope negativo: el servicio no arranca. */
  @ConstructorBinding
  public OpenAnswerKeyTermsProperties {
    if (materialTermsWithReference != null && materialTermsWithReference < 0) {
      throw new IllegalArgumentException(
          "llm.open-answer.key-terms.material-terms-with-reference no puede ser negativo");
    }
  }

  /** Con el tope de la respuesta modelo, como antes del 2026-11-19.
   * @param termsWithReference términos del material con respuesta modelo
   * @param excludeStatement si el enunciado deja de contar
   * @param whenCovered si el enunciado cuenta junto a otro término */
  public OpenAnswerKeyTermsProperties(Integer termsWithReference, Boolean excludeStatement,
      Boolean whenCovered) {
    this(termsWithReference, excludeStatement, whenCovered, Boolean.FALSE);
  }

  /** Sin el enunciado condicional configurado: vale el de defecto.
   * @param termsWithReference términos del material con respuesta modelo
   * @param excludeStatement si el enunciado deja de contar */
  public OpenAnswerKeyTermsProperties(Integer termsWithReference, Boolean excludeStatement) {
    this(termsWithReference, excludeStatement, null, Boolean.FALSE);
  }

  /** @return el tope del material con respuesta modelo, o el de defecto */
  public int materialTermsOrDefault() {
    return materialTermsWithReference == null
        ? DEFAULT_MATERIAL_TERMS_WITH_REFERENCE : materialTermsWithReference;
  }

  /** @return si se excluye el enunciado; sin valor, sí */
  public boolean excludesStatementTerms() {
    return !Boolean.FALSE.equals(excludeStatementTerms);
  }

  /** @return si el enunciado cuenta junto a otro término; sin valor, sí */
  public boolean countsStatementTermsWhenCovered() {
    return !Boolean.FALSE.equals(statementTermsWhenCovered);
  }

  /** @return si la respuesta modelo aporta todos sus términos; sin valor, sí */
  public boolean unlimitsReferenceTerms() {
    return !Boolean.FALSE.equals(unlimitedReferenceTerms);
  }
}
