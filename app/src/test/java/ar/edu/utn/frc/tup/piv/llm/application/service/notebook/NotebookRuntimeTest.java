package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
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
  private final NotebookRuntime runtime = new NotebookRuntime(retrieval, sources, policies);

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
}
