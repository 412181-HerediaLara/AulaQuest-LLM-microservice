package ar.edu.utn.frc.tup.piv.llm.application.exception;

import java.util.List;

/** Quitar un proveedor o un modelo que alguna función usa: 409 con la lista de
 * usos para ofrecer "Ir a Modelos LLM" (ADR-027 §11). */
public class CredentialInUseException extends RuntimeException {
  /** Versión de serialización, fija porque la clase no persiste estado. */
  private static final long serialVersionUID = 1L;

  /** Funciones que lo usan, por ejemplo {@code TUTOR · principal}. */
  private final List<String> usageList;

  /** @param message mensaje para el usuario
   * @param usagesParam funciones que lo usan */
  public CredentialInUseException(String message, List<String> usagesParam) {
    super(message);
    this.usageList = List.copyOf(usagesParam);
  }

  /** @return funciones que lo usan */
  public List<String> usages() {
    return usageList;
  }
}
