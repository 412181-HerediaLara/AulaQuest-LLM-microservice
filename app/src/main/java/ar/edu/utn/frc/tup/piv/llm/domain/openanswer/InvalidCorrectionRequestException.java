package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.List;

/** Pedido de corrección que no cumple las reglas: 400 con cada motivo. */
public class InvalidCorrectionRequestException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Motivos legibles; nunca repiten el texto recibido. */
  private final List<String> reasons;

  /** @param violationsParam motivos del rechazo */
  public InvalidCorrectionRequestException(List<String> violationsParam) {
    super("El pedido de corrección no es válido");
    this.reasons = List.copyOf(violationsParam);
  }

  /** @return los motivos del rechazo */
  public List<String> violations() {
    return reasons;
  }
}
