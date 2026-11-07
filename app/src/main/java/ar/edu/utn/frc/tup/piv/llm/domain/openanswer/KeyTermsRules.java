package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

// Cómo se eligen los términos clave de una pregunta (KeyTerms, registro
// 2026-11-06). `//` y no Javadoc: PMD CommentSize topa el largo de línea.
// - maxFragmentTerms: tope del material sin respuesta modelo.
// - materialTermsWithReference: tope del material con respuesta modelo;
//   0 deja solo los términos de la respuesta modelo.
// - statementTermsFirst: las palabras del enunciado en el material van primero.
// - excludeStatementTerms: las palabras del enunciado dejan de contar.
/** @param maxFragmentTerms tope del material sin respuesta modelo
 * @param materialTermsWithReference tope del material con respuesta modelo
 * @param statementTermsFirst si el enunciado va primero en el material
 * @param excludeStatementTerms si el enunciado deja de contar */
public record KeyTermsRules(
    int maxFragmentTerms,
    int materialTermsWithReference,
    boolean statementTermsFirst,
    boolean excludeStatementTerms) {

  /** Valida los topes: con respuesta modelo, nunca más que sin ella.
   * @throws IllegalArgumentException si un tope sale de rango */
  public KeyTermsRules {
    if (maxFragmentTerms < KeyTerms.MIN_FRAGMENT_TERMS) {
      throw new IllegalArgumentException("El material tiene que aportar al menos un término");
    }
    if (materialTermsWithReference < 0 || materialTermsWithReference > maxFragmentTerms) {
      throw new IllegalArgumentException(
          "Con respuesta modelo el material aporta entre 0 y el tope sin ella");
    }
  }

  // Las reglas anteriores al 2026-11-06: el material suma su tope aunque haya
  // respuesta modelo, y el enunciado cuenta.
  /** @param maxFragmentTerms términos que aporta como máximo el material
   * @param statementTermsFirst si el enunciado va primero
   * @return las reglas anteriores */
  public static KeyTermsRules legacy(int maxFragmentTerms, boolean statementTermsFirst) {
    return new KeyTermsRules(maxFragmentTerms, maxFragmentTerms, statementTermsFirst, false);
  }
}
