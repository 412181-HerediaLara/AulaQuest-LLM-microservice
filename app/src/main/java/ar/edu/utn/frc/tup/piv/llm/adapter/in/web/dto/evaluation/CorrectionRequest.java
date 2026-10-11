package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.evaluation;

import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionCommand;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import java.util.Map;

// Pedido de corrección del docente. Si mantiene la nota (UPHELD)
// no lleva score ni dimensions.
public record CorrectionRequest(
    CorrectionOrigin origin,
    CorrectionOutcome outcome,
    Integer score,
    Map<String, Integer> dimensions,
    String reason) {

  /** @return el comando de aplicación equivalente */
  public CorrectionCommand toCommand() {
    boolean proposes = score != null || dimensions != null;
    return new CorrectionCommand(
        origin,
        outcome,
        proposes ? new CorrectionCommand.Proposed(score, dimensions) : null,
        reason);
  }
}
