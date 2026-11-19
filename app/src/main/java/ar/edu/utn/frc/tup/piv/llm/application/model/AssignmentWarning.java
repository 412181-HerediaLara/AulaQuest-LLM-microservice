package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Advertencia que acompaña a una asignación válida sin bloquearla.
 * @param code identificador estable para que el front elija su texto
 * @param message explicación en español para quien administra */
public record AssignmentWarning(String code, String message) {
  /** El segundo evaluador es de la misma familia que el evaluador principal. */
  public static final String SAME_FAMILY = "EVALUATOR_B_SAME_FAMILY";

  /** @return la advertencia de misma familia */
  public static AssignmentWarning sameFamily() {
    return new AssignmentWarning(SAME_FAMILY,
        "El segundo evaluador es de la misma familia de modelos que el evaluador principal: "
            + "es más probable que se equivoquen igual y el contraste vale menos. Conviene elegir otra familia.");
  }
}
