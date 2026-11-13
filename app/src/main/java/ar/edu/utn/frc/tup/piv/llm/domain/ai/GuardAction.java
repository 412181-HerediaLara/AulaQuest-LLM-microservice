package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Qué hizo el filtro de salida del asistente con la respuesta del modelo. */
public enum GuardAction {
  /** La respuesta llegó al alumno sin cambios. */
  NONE,
  /** Se enmascaró código de la respuesta. */
  TRIMMED,
  /** Se reemplazó la respuesta por filtrar la solución esperada. */
  SOLUTION_HIDDEN;

  /** @param reason motivo del veredicto del filtro de salida
   * @return la acción que corresponde a ese motivo */
  public static GuardAction of(OutputAntiLeakGuard.Reason reason) {
    return reason == OutputAntiLeakGuard.Reason.SOLUTION ? SOLUTION_HIDDEN : TRIMMED;
  }

  /** @param first una acción, puede ser {@code null}
   * @param second otra acción, puede ser {@code null}
   * @return la más severa de las dos: SOLUTION_HIDDEN, luego TRIMMED, luego NONE */
  public static GuardAction mostSevere(GuardAction first, GuardAction second) {
    GuardAction a = first == null ? NONE : first;
    GuardAction b = second == null ? NONE : second;
    return a.compareTo(b) >= 0 ? a : b;
  }
}
