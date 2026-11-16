package ar.edu.utn.frc.tup.piv.llm.adapter.out.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionUnavailableException;

/** Motivo de política que viaja como {@code unavailable_reason} cuando la IA
 * de una corrección queda no disponible (4.70.0). */
final class PolicyUnavailableReason {
  /** Profundidad máxima de la cadena de causas que se recorre. */
  private static final int MAX_DEPTH = 10;

  private PolicyUnavailableReason() {
  }

  /** @param failure falla del camino con IA
   * @return el motivo del resolver que cortó la función si esa fue la causa
   *     (en la falla o en sus causas); fallas del proveedor, plazo o salida
   *     inválida no llevan motivo */
  static String of(Throwable failure) {
    Throwable cause = failure;
    for (int depth = 0; cause != null && depth < MAX_DEPTH; depth++) {
      if (cause instanceof FunctionUnavailableException cut && cut.reason() != null) {
        return wire(cut);
      }
      cause = cause.getCause();
    }
    return null;
  }

  private static String wire(FunctionUnavailableException cut) {
    return switch (cut.reason()) {
      case FUNCTION_OFF -> "FUNCTION_OFF";
      case REQUIRES_TEACHER_KEY -> "FUNCTION_REQUIRES_TEACHER_KEY";
      case KEY_SUSPENDED -> "KEY_SUSPENDED";
      case KEY_NO_BALANCE -> "KEY_NO_BALANCE";
      case STUDENT_CAP -> "STUDENT_CAP";
      case FALLBACK_CAP -> "FALLBACK_CAP";
      case DEPENDENCY -> "DEPENDENCY_UNAVAILABLE";
      case NOT_ASSIGNED -> null;
    };
  }
}
