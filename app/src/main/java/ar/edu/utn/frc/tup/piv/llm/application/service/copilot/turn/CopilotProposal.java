package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotReply;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotFocus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchApplier;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotSkillRules;

// Propuesta validada del modelo: respuesta, parche aplicado y foco del turno.
/**
 * @param reply respuesta ya validada
 * @param applied resultado de aplicar el parche
 * @param focus foco del turno, o nulo
 * @param skillRules reglas de skills con que se validó el parche, para reaplicarlo
 */
record CopilotProposal(CopilotReply reply, CopilotPatchApplier.Result applied, CopilotFocus focus,
    CopilotSkillRules skillRules) {
}
