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

class AgentModelResolutionTest {
  private final FunctionModelAssignmentPort assignments = mock(FunctionModelAssignmentPort.class);
  private final AgentModelResolution resolution = new AgentModelResolution(assignments);

  @Test
  void withoutAnAgentRowItInheritsTheTutorFunction() {
    UUID course = UUID.randomUUID();
    when(assignments.findConfiguration(ModelFunction.AGENT, course)).thenReturn(Optional.empty());

    assertThat(resolution.functionFor(course)).isEqualTo(ModelFunction.TUTOR);
  }

  @Test
  void withAnAgentRowItUsesItsOwnFunction() {
    UUID course = UUID.randomUUID();
    when(assignments.findConfiguration(ModelFunction.AGENT, course))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));

    assertThat(resolution.functionFor(course)).isEqualTo(ModelFunction.AGENT);
  }

  @Test
  void aDisabledAgentRowKeepsInheritingTheTutorFunction() {
    UUID course = UUID.randomUUID();
    when(assignments.findConfiguration(ModelFunction.AGENT, course))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), false)));

    assertThat(resolution.functionFor(course)).isEqualTo(ModelFunction.TUTOR);
  }

  @Test
  void aNullCourseStillResolvesTheGlobalConfiguration() {
    when(assignments.findConfiguration(ModelFunction.AGENT, null))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));

    assertThat(resolution.functionFor(null)).isEqualTo(ModelFunction.AGENT);
  }
}
