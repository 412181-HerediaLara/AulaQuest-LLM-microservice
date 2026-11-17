package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** El agente invoca siempre con su propia función. Sin modelo asignado (del
 * curso o global), o con la fila deshabilitada, queda apagado: el AI Gateway
 * corta la llamada y nunca usa los modelos del Tutor. */
@Service
public class AgentModelResolution implements AgentModelSelection {
  /** Función con la que sale toda llamada del agente, en cualquier curso. */
  private final ModelFunction function;

  /** La función ya no depende de la configuración: no hay herencia del Tutor. */
  public AgentModelResolution() {
    this.function = ModelFunction.AGENT;
  }

  /** {@inheritDoc} */
  @Override
  public ModelFunction functionFor(UUID courseCohortId) {
    return function;
  }
}
