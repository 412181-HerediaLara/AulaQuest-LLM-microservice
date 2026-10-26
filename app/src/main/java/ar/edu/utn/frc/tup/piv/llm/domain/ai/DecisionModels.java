package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Locale;

/** Predicado unico de reconocimiento de modelos de decision tipada (Jev).
 * Sin estado; todos sus miembros son estaticos. */
public final class DecisionModels {

  /** Tipo de modelo de decision tipada. */
  public static final String KIND = "decision";

  /** Prefijo normalizado (minusculas) que identifica a Jev. */
  private static final String JEV_PREFIX = "typesafe/jev";

  private DecisionModels() {
    // utilidad estatica, no instanciable
  }

  /** Determina si {@code modelId} corresponde a decision tipada (Jev).
   * El id se normaliza con {@code trim()} y {@code toLowerCase(ROOT)}.
   * @param modelId id del modelo; {@code null} devuelve {@code false}
   * @return {@code true} si el id normalizado empieza con el prefijo Jev */
  public static boolean isDecision(String modelId) {
    return modelId != null && modelId.trim().toLowerCase(Locale.ROOT).startsWith(JEV_PREFIX);
  }
}
