package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;

/** El pedido HTTP de ChangeSet no cumple el contrato. */
public final class InvalidAuthoringRequestException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Motivos legibles, sin repetir contenido no confiable. */
  private final List<String> violations;

  /** @param violationsParam motivos del rechazo */
  public InvalidAuthoringRequestException(List<String> violationsParam) {
    super("El pedido de ChangeSet no es válido");
    this.violations = List.copyOf(violationsParam);
  }

  /** @return motivos del rechazo */
  public List<String> violations() {
    return violations;
  }
}
