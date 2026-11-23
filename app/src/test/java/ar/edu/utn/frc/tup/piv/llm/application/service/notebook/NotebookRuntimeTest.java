package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.TutorProfile;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicyPort;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El cuaderno del chat usa siempre la política de respaldo vigente y las
 * fuentes propias que ya están listas del alumno. */
class NotebookRuntimeTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req-1", "00-trace-01");

  private final NotebookRetrieval retrieval = mock(NotebookRetrieval.class);
  private final NotebookSourceService sources = mock(NotebookSourceService.class);
  private final SupportPolicyPort policies = mock(SupportPolicyPort.class);
  private final TutorProfileService profiles = mock(TutorProfileService.class);
  private final NotebookTurnService turns = mock(NotebookTurnService.class);
  private final NotebookRuntime runtime = new NotebookRuntime(retrieval, sources, policies, profiles, turns, 4000);

  @Test
  void itRetrievesWithThePolicyThatIsInForce() {
    var policy = new SupportPolicy(0.7, 5, 2);
    var chunk = DocumentChunk.nuevo(COURSE, UUID.randomUUID(), "a.pdf", 1, 0, "texto").conSimilitud(0.9);
    when(policies.current()).thenReturn(policy);
    when(retrieval.retrieve(new NotebookRetrieval.Query(COURSE, ACTOR, "pregunta", Set.of(), Set.of()),
        policy))
        .thenReturn(new NotebookRetrieval.Result(List.of(chunk), List.of()));

    var result = runtime.retrieve(COURSE, ACTOR, "pregunta", Set.of(), Set.of());

    assertThat(result.evidence()).containsExactly(chunk);
    assertThat(result.nearby()).isEmpty();
  }

  @Test
  void theReadySourcesAreTheOnesTheStudentCanAskAbout() {
    UUID first = UUID.randomUUID();
    when(sources.readySourceIds(COURSE, ACTOR)).thenReturn(Set.of(first));

    assertThat(runtime.readySourceIds(COURSE, ACTOR)).containsExactly(first);
  }

  @Test
  void theRetrievedResultIsAnImmutableCopy() {
    var retrieved = new NotebookRuntime.Retrieved(List.of(), List.of());

    assertThat(retrieved.evidence()).isEmpty();
    assertThat(retrieved.nearby()).isEmpty();
    org.assertj.core.api.Assertions.assertThatThrownBy(
        () -> new NotebookRuntime.Retrieved(null, List.of())).isInstanceOf(NullPointerException.class);
  }

  @Test
  void theTutorProfileIsTheOneThatAppliesToTheConversationOfTheStudent() {
    UUID conversation = UUID.randomUUID();
    var socratic = TutorProfile.of(null, TutorProfile.TeachingStyle.SOCRATIC, null, null).withText("Ada", null);
    when(profiles.resolve(COURSE, STUDENT, conversation))
        .thenReturn(new TutorProfileService.Effective(socratic, TutorProfileService.Source.CONVERSATION));

    assertThat(runtime.tutorProfile(COURSE, ACTOR, conversation)).isEqualTo(socratic);
  }

  @Test
  void withoutTheTutorClassifierTheIntentIsNeverDecidedAndWithItItIsAsked() {
    assertThat(runtime.classify("hola", java.time.Duration.ofSeconds(1)).intent()).isNull();

    var classifier = org.mockito.Mockito.mock(ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier.class);
    var decided = new ar.edu.utn.frc.tup.piv.llm.application.service.TutorIntentClassifier.Classification(
        ar.edu.utn.frc.tup.piv.llm.domain.ai.TutorIntent.OFFENSIVE, "m", 1L, null);
    when(classifier.classify("hola", java.time.Duration.ofSeconds(1))).thenReturn(decided);
    runtime.useIntentClassifier(classifier);

    assertThat(runtime.classify("hola", java.time.Duration.ofSeconds(1))).isEqualTo(decided);
  }

  @Test
  void theLengthOfASummaryIsTheConfiguredOne() {
    assertThat(runtime.summaryMaxChars()).isEqualTo(4000);
  }

  @Test
  void theTurnsOfTheNotebookAreDelegatedToTheTurnService() {
    UUID key = UUID.randomUUID();
    when(turns.complete(COURSE, STUDENT, key)).thenReturn(false);

    runtime.beginTurn(COURSE, ACTOR, key);
    runtime.checkpoint(COURSE, STUDENT, key);

    org.mockito.Mockito.verify(turns).begin(COURSE, ACTOR, key);
    org.mockito.Mockito.verify(turns).checkpoint(COURSE, STUDENT, key);
    assertThat(runtime.completeTurn(COURSE, STUDENT, key)).isFalse();
  }

  @Test
  void withoutAResolverTheNotebookAnswersWithTheCourseKey() {
    assertThat(runtime.studentKey(COURSE, ACTOR)).isNull();
  }

  @Test
  void anUsableChosenKeyIsTheOneThatAnswers() {
    var resolver = mock(NotebookKeyResolver.class);
    var use = new ar.edu.utn.frc.tup.piv.llm.application.service.agent.StudentKeyUse(
        new ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.StudentCall(UUID.randomUUID(),
            UUID.randomUUID()), "openai");
    when(resolver.resolve(COURSE, ACTOR)).thenReturn(NotebookKeyChoice.student(use, List.of("openai")));
    runtime.useKeyResolver(resolver);

    assertThat(runtime.studentKey(COURSE, ACTOR)).isSameAs(use);
  }

  @Test
  void aChosenKeyThatIsFailingIsA424AndNeverTheCourseKey() {
    var resolver = mock(NotebookKeyResolver.class);
    when(resolver.resolve(COURSE, ACTOR)).thenReturn(new NotebookKeyChoice(null, NotebookKeyChoice.KEY_FAILING,
        List.of("openai"), true, ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource.STUDENT,
        "quota_exhausted"));
    runtime.useKeyResolver(resolver);

    org.assertj.core.api.Assertions.assertThatThrownBy(() -> runtime.studentKey(COURSE, ACTOR))
        .isInstanceOfSatisfying(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("LLM_STUDENT_KEY_FAILED");
          assertThat(e.params()).containsEntry("provider", "openai").containsEntry("reason", "quota_exhausted");
          assertThat(e.getMessage()).contains("elegí la key del curso");
        });
  }
}
