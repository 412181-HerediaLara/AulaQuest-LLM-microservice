package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Assignment;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort.Candidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/** CODE_AGENT se personaliza por curso como el Tutor y nunca hereda de él. */
class CourseModelAssignmentServiceCodeAgentTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();

  private final CourseModelAssignmentPort courses = mock(CourseModelAssignmentPort.class);
  private final ModelCandidateChainPort global = mock(ModelCandidateChainPort.class);
  private final CourseModelAssignmentService service =
      new CourseModelAssignmentService(courses, global, key -> true);

  private static Candidate chat(UUID id, UUID credential) {
    return new Candidate(id, true, credential, null, "chat", "fake");
  }

  private static ModelCandidateChainPort.RuntimeChain chain(ModelFunction function, UUID id) {
    return new ModelCandidateChainPort.RuntimeChain(function, true, List.of(new ModelCandidateChainPort.ModelCandidate(
        0, new ModelDeploymentSummary(id, "fake", "m", "1", "ENABLED"), UUID.randomUUID())));
  }

  private CourseModelAssignmentService.FunctionView codeAgentView() {
    return service.list(COURSE).stream().filter(v -> v.function() == ModelFunction.CODE_AGENT).findFirst()
        .orElseThrow();
  }

  @Test
  void codeAgentIsListedAndShowsItsOwnGlobalChainNeverTheTutorOne() {
    UUID tutor = UUID.randomUUID();
    UUID codeAgent = UUID.randomUUID();
    when(global.loadRuntime(any())).thenThrow(new IllegalStateException("sin modelo"));
    org.mockito.Mockito.doReturn(chain(ModelFunction.TUTOR, tutor)).when(global).loadRuntime(ModelFunction.TUTOR);
    org.mockito.Mockito.doReturn(chain(ModelFunction.CODE_AGENT, codeAgent)).when(global).loadRuntime(ModelFunction.CODE_AGENT);

    var view = codeAgentView();

    assertThat(view.source()).isEqualTo("GLOBAL");
    assertThat(view.principal()).isEqualTo(codeAgent);
  }

  @Test
  void withoutAnyCodeAgentChainThePrincipalIsNullEvenIfTheTutorHasOne() {
    when(global.loadRuntime(any())).thenThrow(new IllegalStateException("sin modelo"));
    org.mockito.Mockito.doReturn(chain(ModelFunction.TUTOR, UUID.randomUUID())).when(global).loadRuntime(ModelFunction.TUTOR);
    when(courses.find(COURSE, "tutor")).thenReturn(Optional.of(new Assignment(UUID.randomUUID(), List.of(), "ACTIVE")));

    var view = codeAgentView();

    assertThat(view.principal()).isNull();
    assertThat(view.inheritedFrom()).isNull();
  }

  @Test
  void assignAcceptsTwoBackupsAndRejectsRepeatedCredentialsAndThreeBackups() {
    UUID a = UUID.randomUUID();
    UUID b = UUID.randomUUID();
    UUID c = UUID.randomUUID();
    when(courses.candidates(List.of(a, b, c))).thenReturn(List.of(
        chat(a, UUID.randomUUID()), chat(b, UUID.randomUUID()), chat(c, UUID.randomUUID())));

    var view = service.assign(COURSE, ModelFunction.CODE_AGENT, List.of(a, b, c), ACTOR);

    assertThat(view.source()).isEqualTo("COURSE");
    assertThat(view.backups()).containsExactly(b, c);
    verify(courses).replace(COURSE, "code_agent", new Assignment(a, List.of(b, c), "ACTIVE"), ACTOR);

    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.CODE_AGENT,
        List.of(a, b, c, UUID.randomUUID()), ACTOR))
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_SIZE_INVALID", HttpStatus.UNPROCESSABLE_ENTITY,
            java.util.Map.of("max", 2)));

    UUID shared = UUID.randomUUID();
    when(courses.candidates(List.of(a, b))).thenReturn(List.of(chat(a, shared), chat(b, shared)));
    assertThatThrownBy(() -> service.assign(COURSE, ModelFunction.CODE_AGENT, List.of(a, b), ACTOR))
        .satisfies(error -> assertCoded(error, "LLM_CHAIN_PROVIDERS_NOT_DISTINCT",
            HttpStatus.UNPROCESSABLE_ENTITY));
    verify(courses, never()).replace(any(), org.mockito.ArgumentMatchers.eq("tutor"), any(), any());
  }

  @Test
  void resetGoesBackToTheGlobalCodeAgentNotToTheTutor() {
    UUID codeAgent = UUID.randomUUID();
    org.mockito.Mockito.doReturn(chain(ModelFunction.CODE_AGENT, codeAgent)).when(global).loadRuntime(ModelFunction.CODE_AGENT);
    when(courses.delete(COURSE, "code_agent")).thenReturn(true);

    var view = service.reset(COURSE, ModelFunction.CODE_AGENT);

    assertThat(view.source()).isEqualTo("GLOBAL");
    assertThat(view.principal()).isEqualTo(codeAgent);
    verify(global, never()).loadRuntime(ModelFunction.TUTOR);
  }
}
