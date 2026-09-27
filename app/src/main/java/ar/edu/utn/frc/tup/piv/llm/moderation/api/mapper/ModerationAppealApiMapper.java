package ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper;

import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.CreateModerationAppealRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationAppealResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreateModerationAppealCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationAppeal;

/** Mapper estático entre DTOs de transporte HTTP y modelos de aplicación/dominio. */
public final class ModerationAppealApiMapper {

  private ModerationAppealApiMapper() { }

  /**
   * @param request payload de solicitud de apelación
   * @param userId id del usuario autenticado que presenta la apelación
   * @return el comando de aplicación equivalente
   */
  public static CreateModerationAppealCommand toCommand(
      CreateModerationAppealRequest request, String userId) {
    return new CreateModerationAppealCommand(request.incidentId(), userId, request.appealReason());
  }

  /**
   * @param appeal apelación de dominio a exponer
   * @return el payload de respuesta equivalente
   */
  public static ModerationAppealResponse toResponse(ModerationAppeal appeal) {
    return new ModerationAppealResponse(
        new ModerationAppealResponse.Identity(
            appeal.getId(), appeal.getIncidentId(), appeal.getUserId()),
        new ModerationAppealResponse.Details(appeal.getAppealReason(), appeal.getStatus()),
        new ModerationAppealResponse.Audit(appeal.getCreatedAt(), appeal.getUpdatedAt()));
  }
}
