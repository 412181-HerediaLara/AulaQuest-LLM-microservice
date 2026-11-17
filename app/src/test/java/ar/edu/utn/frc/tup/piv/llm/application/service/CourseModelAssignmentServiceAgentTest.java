package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Assignment;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** AGENT se muestra como CODE_AGENT desde la 4.95.0: su modelo del curso o el global propio, y nunca el del
 * Tutor. Sin modelo propio el principal es nulo (apagado) e {@code inherited_from} siempre viaja nulo. */
class CourseModelAssignmentServiceAgentTest {
  private static final UUID COURSE = UUID.randomUUID();

  private final CourseModelAssignmentPort courses = mock(CourseModelAssignmentPort.class);
  private final ModelCandidateChainPort global = mock(ModelCandidateChainPort.class);
  private final CourseModelAssignmentService service =
      new CourseModelAssignmentService(courses, global, key -> true);

  private static ModelCandidateChainPort.RuntimeChain chain(ModelFunction function, UUID id) {
    return new ModelCandidateChainPort.RuntimeChain(function, true, List.of(new ModelCandidateChainPort.ModelCandidate(
        0, new ModelDeploymentSummary(id, "fake", "m", "1", "ENABLED"), UUID.randomUUID())));
  }

  private CourseModelAssignmentService.FunctionView agentView() {
    return service.list(COURSE).stream().filter(v -> v.function() == ModelFunction.AGENT).findFirst().orElseThrow();
  }

  @Test
  void withoutItsOwnModelTheAgentShowsNoneEvenIfTheTutorHasOneInTheCourseAndGlobally() {
    when(global.loadRuntime(any())).thenThrow(new FunctionModelNotAssignedException(ModelFunction.AGENT));
    doReturn(chain(ModelFunction.TUTOR, UUID.randomUUID())).when(global).loadRuntime(ModelFunction.TUTOR);
    when(courses.find(COURSE, "tutor")).thenReturn(Optional.of(new Assignment(UUID.randomUUID(), List.of(), "ACTIVE")));

    var view = agentView();

    assertThat(view.source()).isEqualTo("GLOBAL");
    assertThat(view.principal()).as("antes mostraba el modelo del tutor").isNull();
    assertThat(view.inheritedFrom()).isNull();
  }

  @Test
  void theAgentShowsItsOwnGlobalModelNeverTheTutorOne() {
    UUID agent = UUID.randomUUID();
    when(global.loadRuntime(any())).thenThrow(new FunctionModelNotAssignedException(ModelFunction.EVALUATOR));
    doReturn(chain(ModelFunction.TUTOR, UUID.randomUUID())).when(global).loadRuntime(ModelFunction.TUTOR);
    doReturn(chain(ModelFunction.AGENT, agent)).when(global).loadRuntime(ModelFunction.AGENT);

    var view = agentView();

    assertThat(view.source()).isEqualTo("GLOBAL");
    assertThat(view.principal()).isEqualTo(agent);
    assertThat(view.inheritedFrom()).isNull();
  }

  @Test
  void theAgentShowsItsCourseModelWhenTheCourseCustomizesIt() {
    UUID own = UUID.randomUUID();
    when(global.loadRuntime(any())).thenThrow(new FunctionModelNotAssignedException(ModelFunction.AGENT));
    when(courses.find(COURSE, "agent")).thenReturn(Optional.of(new Assignment(own, List.of(), "ACTIVE")));

    var view = agentView();

    assertThat(view.source()).isEqualTo("COURSE");
    assertThat(view.principal()).isEqualTo(own);
    assertThat(view.inheritedFrom()).isNull();
  }

  @Test
  void resettingTheCourseAgentGoesBackToTheGlobalAgentOrToNoModelNotToTheTutor() {
    when(global.loadRuntime(any())).thenThrow(new FunctionModelNotAssignedException(ModelFunction.AGENT));
    doReturn(chain(ModelFunction.TUTOR, UUID.randomUUID())).when(global).loadRuntime(ModelFunction.TUTOR);
    when(courses.delete(COURSE, "agent")).thenReturn(true);

    var withoutGlobal = service.reset(COURSE, ModelFunction.AGENT);

    assertThat(withoutGlobal.source()).isEqualTo("GLOBAL");
    assertThat(withoutGlobal.principal()).as("sin modelo global el agente queda apagado").isNull();
    assertThat(withoutGlobal.inheritedFrom()).isNull();

    UUID agent = UUID.randomUUID();
    doReturn(chain(ModelFunction.AGENT, agent)).when(global).loadRuntime(ModelFunction.AGENT);

    assertThat(service.reset(COURSE, ModelFunction.AGENT).principal()).isEqualTo(agent);
  }
}
