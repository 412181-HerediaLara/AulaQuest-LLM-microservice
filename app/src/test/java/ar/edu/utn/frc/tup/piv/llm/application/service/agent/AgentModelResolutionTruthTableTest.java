package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Tabla de verdad de hoy de la función del agente: AGENT solo con una fila habilitada (del curso o global); sin
 * fila o con la fila deshabilitada hereda la del TUTOR. */
class AgentModelResolutionTruthTableTest {
  private static final UUID COURSE = UUID.randomUUID();

  private final FunctionModelAssignmentPort assignments = mock(FunctionModelAssignmentPort.class);
  private final AgentModelResolution resolution = new AgentModelResolution(assignments);

  @Test
  void anEnabledAgentRowKeepsTheAgentFunction() {
    when(assignments.findConfiguration(ModelFunction.AGENT, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));

    assertThat(resolution.functionFor(COURSE)).isEqualTo(ModelFunction.AGENT);
  }

  @Test
  void aDisabledAgentRowInheritsTheTutorFunction() {
    when(assignments.findConfiguration(ModelFunction.AGENT, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), false)));

    assertThat(resolution.functionFor(COURSE)).isEqualTo(ModelFunction.TUTOR);
  }

  @Test
  void withoutAnAgentRowTheAgentInheritsTheTutorFunction() {
    when(assignments.findConfiguration(ModelFunction.AGENT, COURSE)).thenReturn(Optional.empty());

    assertThat(resolution.functionFor(COURSE)).isEqualTo(ModelFunction.TUTOR);
  }
}
