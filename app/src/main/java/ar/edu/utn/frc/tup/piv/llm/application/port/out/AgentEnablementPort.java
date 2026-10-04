package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Habilitación del @agente por curso-cohorte (LLM-S18-H01, #4050). */
public interface AgentEnablementPort {
  /** @param courseCohortId curso-cohorte de la mención
   * @return {@code true} si el curso tiene el agente habilitado; un curso sin
   *     configuración no lo tiene */
  boolean isEnabled(UUID courseCohortId);
}
