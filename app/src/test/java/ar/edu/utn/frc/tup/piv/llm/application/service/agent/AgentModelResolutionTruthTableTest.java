package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Tabla de verdad de la función del agente desde V276: siempre AGENT. Con una fila habilitada (del curso o
 * global) la organización sirve; sin fila o con la fila deshabilitada el agente queda apagado y nunca consulta
 * ni usa el modelo del TUTOR. */
class AgentModelResolutionTruthTableTest {
  private static final UUID COURSE = UUID.randomUUID();

  private final FunctionModelAssignmentPort assignments = mock(FunctionModelAssignmentPort.class);
  private final AgentModelResolution resolution = new AgentModelResolution();

  @Test
  void anEnabledAgentRowKeepsTheAgentFunctionAndServes() {
    when(assignments.findConfiguration(ModelFunction.AGENT, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));

    assertThat(resolution.functionFor(COURSE)).isEqualTo(ModelFunction.AGENT);
    assertThat(organizationServes()).isTrue();
  }

  @Test
  void aDisabledAgentRowLeavesTheAgentOffWithoutTheTutor() {
    when(assignments.findConfiguration(ModelFunction.AGENT, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), false)));

    assertThat(resolution.functionFor(COURSE)).isEqualTo(ModelFunction.AGENT);
    assertThat(organizationServes()).isFalse();
    verify(assignments, never()).findConfiguration(ModelFunction.TUTOR, COURSE);
  }

  @Test
  void withoutAnAgentRowTheAgentIsOffWithoutTheTutor() {
    when(assignments.findConfiguration(ModelFunction.AGENT, COURSE)).thenReturn(Optional.empty());
    when(assignments.findConfiguration(ModelFunction.TUTOR, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));

    assertThat(resolution.functionFor(COURSE)).isEqualTo(ModelFunction.AGENT);
    assertThat(organizationServes()).isFalse();
    verify(assignments, never()).findConfiguration(ModelFunction.TUTOR, COURSE);
  }

  // Lo mismo que consulta el AI Gateway para la función que devolvió la resolución.
  private boolean organizationServes() {
    ModelFunction function = resolution.functionFor(COURSE);
    return !FunctionAvailabilityResolver.ORGANIZATION_ONLY.organization(FunctionAvailabilityResolver.query(
        function, null, () -> assignments.findConfiguration(function, COURSE))).unavailable();
  }
}
