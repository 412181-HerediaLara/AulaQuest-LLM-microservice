package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Prompt detallado que aprobó el docente para la versión de rúbrica con que
 * se evalúa un intento (V172). Es de solo lectura: una versión publicada es
 * inmutable. */
public interface ApprovedEvaluatorPromptPort {

  /** @param rubricVersionId versión de rúbrica aplicada al intento
   * @return su prompt detallado aprobado, si lo tiene */
  Optional<String> approvedPromptOf(UUID rubricVersionId);
}
