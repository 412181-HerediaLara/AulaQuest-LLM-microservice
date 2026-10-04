package ar.edu.utn.frc.tup.piv.llm.moderation.application.port;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ModerationDecisionCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationDecision;

/** Entrada del flujo EP-08 (H03-01): veredicto y severidad de un candidato
 * con su contexto. La idempotencia se chequea antes de llamar al proveedor. */
public interface ModerationCandidateDecisionUseCase {

  /** @param command candidato, contexto y clave de idempotencia
   * @return la decisión nueva, o la vigente si la clave ya estaba decidida */
  ModerationDecision decideCandidate(ModerationDecisionCommand command);
}
