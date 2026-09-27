package ar.edu.utn.frc.tup.piv.llm.moderation.application.exception;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Excepción de negocio lanzada ante un segundo intento de apelar el mismo
 * incidente (HTTP 409 Conflict). */
public final class AppealAlreadyExistsException extends ResponseStatusException {

  private static final long serialVersionUID = 1L;

  /** Id de la apelación ya existente para el incidente. */
  private final UUID existingAppealId;

  /** @param existingAppealIdParam id de la apelación ya existente */
  public AppealAlreadyExistsException(UUID existingAppealIdParam) {
    super(HttpStatus.CONFLICT, "appeal_already_exists");
    this.existingAppealId = existingAppealIdParam;
  }

  /** @return id de la apelación ya existente para el incidente */
  public UUID getExistingAppealId() {
    return existingAppealId;
  }
}
