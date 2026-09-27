package ar.edu.utn.frc.tup.piv.llm.moderation.application.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreateModerationAppealCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationAppeal;
import java.util.UUID;

/** Puerto de entrada (caso de uso) para gestión de apelaciones de moderación
 * (LLM-S12-H01). */
public interface ModerationAppealUseCase {

  /** @param command datos de la apelación a crear
   * @return la apelación creada */
  ModerationAppeal createAppeal(CreateModerationAppealCommand command);

  /** @param appealId id de la apelación a consultar
   * @param authenticatedUserId id del usuario autenticado que hace el pedido
   * @return la apelación, si el usuario es su dueño */
  ModerationAppeal getAppeal(UUID appealId, String authenticatedUserId);
}
