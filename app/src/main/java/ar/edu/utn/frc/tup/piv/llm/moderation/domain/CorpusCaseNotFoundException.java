package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.UUID;

/** El caso pedido no existe (HTTP 404). */
public class CorpusCaseNotFoundException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param id caso pedido */
  public CorpusCaseNotFoundException(UUID id) {
    super("Caso del corpus no encontrado: " + id);
  }
}
