package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.application.service.copilot.prompt.CopilotReply;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotFocus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotInheritedRubric;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchApplier;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotSkillRules;

// Propuesta validada del modelo: respuesta, parche aplicado y foco del turno.
/**
 * @param reply respuesta ya validada
 * @param applied resultado de aplicar el parche
 * @param focus foco del turno, o nulo
 * @param skillRules reglas de skills con que se validó el parche, para reaplicarlo
 * @param inherited rúbrica heredable con que se validó el parche, o nulo
 */
record CopilotProposal(CopilotReply reply, CopilotPatchApplier.Result applied, CopilotFocus focus,
    CopilotSkillRules skillRules, CopilotInheritedRubric inherited) {

  /**
   * Propuesta sin herencia de rúbrica administrada.
   * @param replyParam respuesta ya validada
   * @param appliedParam resultado de aplicar el parche
   * @param focusParam foco del turno, o nulo
   * @param skillRulesParam reglas de skills
   */
  CopilotProposal(CopilotReply replyParam, CopilotPatchApplier.Result appliedParam, CopilotFocus focusParam,
      CopilotSkillRules skillRulesParam) {
    this(replyParam, appliedParam, focusParam, skillRulesParam, null);
  }
}
