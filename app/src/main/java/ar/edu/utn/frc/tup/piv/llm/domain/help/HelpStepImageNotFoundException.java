package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.UUID;

/** La imagen de paso pedida no existe o no corresponde a quien la pide. */
public class HelpStepImageNotFoundException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /**
   * @param id identificador de la imagen que no se encontró
   */
  public HelpStepImageNotFoundException(UUID id) {
    super("Imagen de paso no encontrada: " + id);
  }
}
