package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.turn;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.CopilotStage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotPatchOp;
import java.util.List;

/** Clasifica las operaciones del modelo que esperan al docente. */
final class CopilotPendingOps {

  private CopilotPendingOps() {
  }

  /**
   * @param op operación del modelo
   * @param current etapa de la sesión en el turno
   * @return la etapa de la propuesta que espera al docente, o nulo si la
   *     operación se aplica directo
   */
  static CopilotStage stage(CopilotPatchOp op, CopilotStage current) {
    if (op instanceof CopilotPatchOp.UpsertDimension || op instanceof CopilotPatchOp.RemoveDimension) {
      return current == CopilotStage.CRITERIA ? CopilotStage.CRITERIA : CopilotStage.FOCUS;
    }
    if (op instanceof CopilotPatchOp.SetLevels) {
      return CopilotStage.CRITERIA;
    }
    if (op instanceof CopilotPatchOp.SelectSkill || op instanceof CopilotPatchOp.AttachSkillMarkdown
        || op instanceof CopilotPatchOp.RemoveSkill || op instanceof CopilotPatchOp.SetSkillsDecision) {
      return CopilotStage.SKILLS;
    }
    return null;
  }

  /**
   * @param ops operaciones del modelo, en orden
   * @param current etapa de la sesión en el turno
   * @return las que se aplican directo, en el mismo orden
   */
  static List<CopilotPatchOp> direct(List<CopilotPatchOp> ops, CopilotStage current) {
    return ops.stream().filter(op -> stage(op, current) == null).toList();
  }
}
