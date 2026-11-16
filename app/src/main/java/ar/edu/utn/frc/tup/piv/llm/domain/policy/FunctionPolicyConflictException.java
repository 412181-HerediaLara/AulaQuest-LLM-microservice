package ar.edu.utn.frc.tup.piv.llm.domain.policy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;

/** Otro cambio ganó: la política ya no está en la versión leída. */
public class FunctionPolicyConflictException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /**
   * @param organizationId organización de la política
   * @param function función de la política
   * @param expectedVersion versión esperada (0 = que no existiera)
   * @param cause causa de la base, o {@code null}
   */
  public FunctionPolicyConflictException(
      UUID organizationId, ModelFunction function, int expectedVersion,
      Throwable cause) {
    super("La política de " + function + " de la organización "
        + organizationId + " cambió: se esperaba la versión "
        + expectedVersion, cause);
  }
}
