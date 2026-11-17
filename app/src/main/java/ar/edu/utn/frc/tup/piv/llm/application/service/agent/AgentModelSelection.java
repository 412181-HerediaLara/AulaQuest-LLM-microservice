package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;

/** Resuelve qué función de modelo usa el agente para una cohorte. */
@FunctionalInterface
public interface AgentModelSelection {
  /** @param courseCohortId cohorte de la mención, o {@code null}
   * @return la función con la que se invoca al modelo: siempre {@code AGENT} */
  ModelFunction functionFor(UUID courseCohortId);
}
