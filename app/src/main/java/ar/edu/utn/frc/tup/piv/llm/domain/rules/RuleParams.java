package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import java.util.List;

/**
 * Parámetros que el docente puede ajustar. Hoy es solo la lista de términos de
 * la materia; es el único parámetro libre y está acotado.
 *
 * @param domainTerms términos de la materia, ya validados
 */
public record RuleParams(List<String> domainTerms) {

  /** Cantidad máxima de términos que se consideran. */
  public static final int MAX_TERMS = 50;

  /** Largo máximo de un término. */
  public static final int MAX_TERM_LENGTH = 40;

  /** Quita vacíos, repetidos y excesos, y acota largo y cantidad. */
  public RuleParams {
    domainTerms = clean(domainTerms);
  }

  private static List<String> clean(List<String> terms) {
    if (terms == null) {
      return List.of();
    }
    return terms.stream()
        .filter(term -> term != null && !term.isBlank())
        .map(String::strip)
        .filter(term -> term.length() <= MAX_TERM_LENGTH)
        .distinct()
        .limit(MAX_TERMS)
        .toList();
  }

  /**
   * Parámetros por defecto: sin lista de términos.
   *
   * @return parámetros vacíos
   */
  public static RuleParams none() {
    return new RuleParams(List.of());
  }
}
