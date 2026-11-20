package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

// Cómo se eligen los términos clave de una pregunta (KeyTerms, registro
// 2026-11-06). `//` y no Javadoc: PMD CommentSize topa el largo de línea.
// - maxFragmentTerms: tope del material sin respuesta modelo.
// - materialTermsWithReference: tope del material con respuesta modelo;
//   0 deja solo los términos de la respuesta modelo.
// - statementTermsFirst: las palabras del enunciado en el material van primero.
// - excludeStatementTerms: las palabras del enunciado dejan de contar.
// - statementTermsWhenCovered: con excludeStatementTerms, las palabras del
//   enunciado que están en la referencia vuelven, pero solo cuentan si la
//   respuesta cubre también otro término (registro 2026-11-16).
// - unlimitedReferenceTerms: la respuesta modelo aporta todos sus términos, sin
//   el tope de 15 (registro 2026-11-19).
/** @param maxFragmentTerms tope del material sin respuesta modelo
 * @param materialTermsWithReference tope del material con respuesta modelo
 * @param statementTermsFirst si el enunciado va primero en el material
 * @param excludeStatementTerms si el enunciado deja de contar
 * @param statementTermsWhenCovered si el enunciado cuenta junto a otro término
 * @param unlimitedReferenceTerms si la respuesta modelo aporta todos */
public record KeyTermsRules(
    int maxFragmentTerms,
    int materialTermsWithReference,
    boolean statementTermsFirst,
    boolean excludeStatementTerms,
    boolean statementTermsWhenCovered,
    boolean unlimitedReferenceTerms) {

  /** Las reglas con el tope de la respuesta modelo, como antes del 2026-11-19.
   * @param maxTerms tope del material sin respuesta modelo
   * @param termsWithReference tope del material con respuesta modelo
   * @param statementFirst si el enunciado va primero en el material
   * @param excludeStatement si el enunciado deja de contar
   * @param whenCovered si el enunciado cuenta junto a otro término */
  public KeyTermsRules(int maxTerms, int termsWithReference, boolean statementFirst,
      boolean excludeStatement, boolean whenCovered) {
    this(maxTerms, termsWithReference, statementFirst, excludeStatement, whenCovered, false);
  }

  /** Las reglas sin el enunciado condicional, como antes del 2026-11-16.
   * @param maxTerms tope del material sin respuesta modelo
   * @param termsWithReference tope del material con respuesta modelo
   * @param statementFirst si el enunciado va primero en el material
   * @param excludeStatement si el enunciado deja de contar */
  public KeyTermsRules(int maxTerms, int termsWithReference, boolean statementFirst,
      boolean excludeStatement) {
    this(maxTerms, termsWithReference, statementFirst, excludeStatement, false);
  }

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
