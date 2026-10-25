package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Tipo de pregunta teórica; el orden desempata el reparto.
 *
 * <p>Los nombres son los del banco de teóricos ({@code ItemType}). Antes,
 * {@code SHORT_ANSWER} era {@code SINGLE_WORD} y {@code OPEN_ANSWER} era
 * {@code ESSAY}. Ver la adenda de unificación en
 * {@code docs/contracts/adendas/unificacion-tipos-generador.md}.
 */
public enum QuestionType {
  /** Opción múltiple con una sola opción correcta. */
  MULTIPLE_CHOICE,
  /** Afirmación que se responde verdadero o falso. */
  TRUE_FALSE,
  /** Pregunta cuya respuesta es una única palabra. */
  SHORT_ANSWER,
  /** Pregunta de desarrollo, corregida por el docente. */
  OPEN_ANSWER,
  /** Emparejar cada elemento de una lista con uno de otra. */
  MATCHING,
  /** Ordenar una lista de elementos. */
  ORDERING,
  /** Texto con huecos; cada hueco se completa eligiendo entre opciones. */
  MISSING_WORD,
  /** Respuesta numérica con un margen aceptado. */
  NUMERIC,
  /** Texto con huecos; cada hueco tiene su propio tipo y puntaje. */
  CLOZE;

  /**
   * Nombre con el que se guardó el tipo antes del renombre. Lo usan las huellas
   * de los pedidos guardados antes del cambio; el resto de los tipos no cambia.
   *
   * @return el nombre anterior, o el nombre actual si el tipo no se renombró
   */
  public String legacyName() {
    return switch (this) {
      case SHORT_ANSWER -> "SINGLE_WORD";
      case OPEN_ANSWER -> "ESSAY";
      default -> name();
    };
  }

  /**
   * Lee un tipo guardado, con el nombre actual o con el anterior al renombre.
   * Es el único lugar donde viven los nombres viejos.
   *
   * @param stored el valor de la columna
   * @return el tipo
   * @throws IllegalArgumentException si no es ningún tipo conocido
   */
  public static QuestionType fromStored(String stored) {
    return switch (stored) {
      case "SINGLE_WORD" -> SHORT_ANSWER;
      case "ESSAY" -> OPEN_ANSWER;
      default -> valueOf(stored);
    };
  }
}
