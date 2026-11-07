package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import org.springframework.boot.context.properties.ConfigurationProperties;

// Reglas de los términos clave del camino sin IA (llm.open-answer.key-terms.*,
// registro 2026-11-06). `//` y no Javadoc, como OpenAnswerMaterialProperties.
// - materialTermsWithReference: términos que suma el material cuando hay
//   respuesta modelo; sin valor, 0.
// - excludeStatementTerms: si las palabras del enunciado dejan de contar;
//   sin valor, true.
@ConfigurationProperties(prefix = "llm.open-answer.key-terms")
public record OpenAnswerKeyTermsProperties(
    Integer materialTermsWithReference,
    Boolean excludeStatementTerms) {

  /** Términos del material con respuesta modelo cuando no se configura. */
  public static final int DEFAULT_MATERIAL_TERMS_WITH_REFERENCE = 0;

  /** No acepta un tope negativo: el servicio no arranca. */
  public OpenAnswerKeyTermsProperties {
    if (materialTermsWithReference != null && materialTermsWithReference < 0) {
      throw new IllegalArgumentException(
          "llm.open-answer.key-terms.material-terms-with-reference no puede ser negativo");
    }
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
}
