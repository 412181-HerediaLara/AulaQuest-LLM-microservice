package ar.edu.utn.frc.tup.piv.llm.moderation.application.exception;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.Map;
import java.util.UUID;

/** Excepción de negocio lanzada ante un segundo intento de apelar el mismo
 * incidente (HTTP 409 Conflict). */
public final class AppealAlreadyExistsException extends CodedException {

  private static final long serialVersionUID = 1L;

  /** Id de la apelación ya existente para el incidente. */
  private final UUID existingAppealId;

  /** @param existingAppealIdParam id de la apelación ya existente */
  public AppealAlreadyExistsException(UUID existingAppealIdParam) {
    super(
        CatalogCodes.LLM_APPEAL_ALREADY_EXISTS,
        "appeal_already_exists",
        existingAppealIdParam == null
            ? Map.of()
            : Map.of("appealId", existingAppealIdParam.toString()));
    this.existingAppealId = existingAppealIdParam;
  }

  /** @return id de la apelación ya existente para el incidente */
  public UUID getExistingAppealId() {
    return existingAppealId;
  }
}
