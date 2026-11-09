package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Instrucciones docentes de la versión de rúbrica con que se evalúa un
 * intento: el prompt detallado aprobado (V172) o, si no hay, el del docente.
 * Se piden solo si la calibración vigente las usó. Solo lectura. */
public interface ApprovedEvaluatorPromptPort {

  /** @param rubricVersionId versión de rúbrica aplicada al intento
   * @return sus instrucciones docentes, si tiene alguna no vacía */
  Optional<String> approvedPromptOf(UUID rubricVersionId);
}
