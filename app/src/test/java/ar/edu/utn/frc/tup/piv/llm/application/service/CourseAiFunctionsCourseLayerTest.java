package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiFunctionsReadPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiFunctionsService.FunctionState;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** El panel de funciones del curso respeta la capa de Cursos: con la IA
 * apagada en Cursos ({@code NO_AI}) toda función que la llamada real corta
 * figura no disponible; con IA, o si Cursos no responde, no cambia nada. */
class CourseAiFunctionsCourseLayerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID VIEWER = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-18T12:00:00Z");
  private static final String AVAILABLE = "AVAILABLE";
  private static final String UNAVAILABLE = "UNAVAILABLE";

  private CourseAiFunctionsService service() {
    var configs = mock(FunctionModelAssignmentPort.class);
    when(configs.findConfiguration(any(ModelFunction.class), eq(COURSE)))
        .thenReturn(Optional.of(new FunctionModelConfiguration(UUID.randomUUID(), true)));
    var organizations = mock(PersonalKeyOrganization.class);
    when(organizations.organizationOfCourse(COURSE)).thenReturn(Optional.of(ORG));
    var policies = new FunctionPolicyContext(mock(FunctionPolicyPort.class), organizations,
        mock(FallbackSpendPort.class), mock(ModelDeploymentPort.class), Clock.fixed(NOW, ZoneOffset.UTC));
    var routing = mock(PersonalKeyRouting.class);
    when(routing.policies()).thenReturn(policies);
    when(routing.inspect(any(), any())).thenReturn(PersonalKeyRouting.KeyCheck.ABSENT);
    when(routing.resolve(any(), any())).thenReturn(Optional.empty());
    return new CourseAiFunctionsService(routing, configs, mock(ModelCandidateChainPort.class),
        mock(FallbackSpendPort.class), mock(PersonalKeyActivationService.class),
        mock(CourseAiFunctionsReadPort.class));
  }

  private static CourseAiGuard guard(CourseAiMode mode) {
    return new CourseAiGuard(course -> mode);
  }

  private static Map<ModelFunction, String> statuses(List<FunctionState> states) {
    return states.stream().collect(Collectors.toMap(FunctionState::function, FunctionState::effectiveStatus));
  }

  @Test
  void courseWithAiOffInCoursesReportsEveryFunctionUnavailable() {
    var baseline = statuses(service().view(COURSE, VIEWER));
    assertThat(baseline).containsEntry(ModelFunction.EVALUATOR, AVAILABLE);
    var service = service();
    service.setCourseAi(guard(CourseAiMode.NO_AI));

    var states = service.view(COURSE, VIEWER);

    assertThat(states).isNotEmpty().allSatisfy(state -> {
      assertThat(state.effectiveStatus()).isEqualTo(UNAVAILABLE);
      assertThat(state.unavailableReason()).isEqualTo("COURSE_AI_DISABLED");
      // El modo es la política del ADMIN y no cambia por la capa de Cursos.
      assertThat(state.effectiveMode()).isEqualTo("ORGANIZATION");
    });
  }

  @Test
  void inProcessEmbeddingsStayAvailableBecauseTheGuardLetsThemRunWithoutAi() {
    var service = service();
    service.setCourseAi(guard(CourseAiMode.NO_AI));
    var embeddings = mock(InProcessEmbeddings.class);
    when(embeddings.forCourse(COURSE)).thenReturn(true);
    service.setInProcessEmbeddings(embeddings);

    var states = service.view(COURSE, VIEWER);
    assertThat(states).filteredOn(state -> state.function() == ModelFunction.EMBEDDING)
        .singleElement().satisfies(state -> assertThat(state.unavailableReason()).isNull());
    assertThat(states).filteredOn(state -> state.function() != ModelFunction.EMBEDDING)
        .allSatisfy(state -> assertThat(state.unavailableReason()).isEqualTo("COURSE_AI_DISABLED"));
    var statuses = statuses(states);

    assertThat(statuses).containsEntry(ModelFunction.EMBEDDING, AVAILABLE)
        .containsEntry(ModelFunction.EVALUATOR, UNAVAILABLE)
        .containsEntry(ModelFunction.TUTOR, UNAVAILABLE);
  }

  @Test
  void externalEmbeddingsAreUnavailableWhenCoursesHasAiOff() {
    var service = service();
    service.setCourseAi(guard(CourseAiMode.NO_AI));
    service.setInProcessEmbeddings(mock(InProcessEmbeddings.class));

    assertThat(statuses(service.view(COURSE, VIEWER))).containsEntry(ModelFunction.EMBEDDING, UNAVAILABLE);
  }

  @Test
  void courseWithAiOnInCoursesKeepsTheResolverStatus() {
    var baseline = statuses(service().view(COURSE, VIEWER));
    var service = service();
    service.setCourseAi(guard(CourseAiMode.AI_ENABLED));

    var states = service.view(COURSE, VIEWER);
    assertThat(states).allSatisfy(state -> assertThat(state.unavailableReason()).isNull());
    assertThat(statuses(states)).isEqualTo(baseline)
        .containsEntry(ModelFunction.EVALUATOR, AVAILABLE)
        .containsEntry(ModelFunction.EMBEDDING, AVAILABLE);
  }

  @Test
  void unknownCourseModeDoesNotInventAnOff() {
    var baseline = statuses(service().view(COURSE, VIEWER));
    var service = service();
    service.setCourseAi(guard(CourseAiMode.UNKNOWN));

    var states = service.view(COURSE, VIEWER);
    assertThat(states).allSatisfy(state -> assertThat(state.unavailableReason()).isNull());
    assertThat(statuses(states)).isEqualTo(baseline);
  }
}
