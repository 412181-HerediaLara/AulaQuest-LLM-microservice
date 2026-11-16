package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookChunkSearchPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Recuperación combinada del cuaderno: el material del curso y las fuentes
 * propias se unen por puntaje, y sin fuentes propias no se vectoriza nada. */
class NotebookRetrievalTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID OWN_SOURCE = UUID.randomUUID();
  private static final CallerIdentity ACTOR = CallerIdentity.ofUser(STUDENT, "req-1", "00-trace-01");
  private static final SupportPolicy POLICY = new SupportPolicy(0.5, 4, 1);

  private final RagQueryService courseQuery = mock(RagQueryService.class);
  private final NotebookChunkSearchPort ownSearch = mock(NotebookChunkSearchPort.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private NotebookRetrieval retrieval;

  @BeforeEach
  void setUp() {
    retrieval = new NotebookRetrieval(courseQuery, ownSearch, embeddings);
    when(embeddings.embed(any(), any(Duration.class)))
        .thenReturn(new EmbeddingResult(new float[] {0.1f, 0.2f}, "fake", "modelo-1"));
  }

  private static DocumentChunk chunk(UUID documentId, String text, double score) {
    return DocumentChunk.nuevo(COURSE, documentId, documentId + ".pdf", 1, 0, text).conSimilitud(score);
  }

  @Test
  void itSearchesBothCorporaAndKeepsTheEvidence() {
    UUID courseDoc = UUID.randomUUID();
    when(courseQuery.retrieveCohortContext(eq(COURSE), eq("¿qué es una pila?"), anyInt(), eq(true),
        eq(Set.of(courseDoc)))).thenReturn(List.of(chunk(courseDoc, "Una pila es LIFO.", 0.9)));
    when(ownSearch.search(eq(COURSE), eq(STUDENT), any(float[].class), anyInt(), eq(Set.of(OWN_SOURCE)),
        eq("modelo-1"))).thenReturn(List.of(chunk(OWN_SOURCE, "Mi resumen de pilas.", 0.8)));

    var result = retrieval.retrieve(COURSE, ACTOR, "¿qué es una pila?", Set.of(courseDoc), Set.of(OWN_SOURCE),
        POLICY);

    assertThat(result.evidence()).extracting(DocumentChunk::documentId)
        .containsExactlyInAnyOrder(courseDoc, OWN_SOURCE);
    assertThat(result.nearby()).isEmpty();
  }

  @Test
  void withoutChosenOwnSourcesTheQuestionIsNotVectorizedForThem() {
    UUID courseDoc = UUID.randomUUID();
    when(courseQuery.retrieveCohortContext(any(), any(), anyInt(), anyBoolean(), any()))
        .thenReturn(List.of(chunk(courseDoc, "Una pila es LIFO.", 0.9)));

    var result = retrieval.retrieve(COURSE, ACTOR, "¿qué es una pila?", Set.of(courseDoc), Set.of(), POLICY);

    assertThat(result.evidence()).hasSize(1);
    verify(embeddings, never()).embed(any(), any(Duration.class));
    verify(ownSearch, never()).search(any(), any(), any(), anyInt(), any(), any());
  }

  @Test
  void withoutAnyCandidateThereIsNothingToAnswerWith() {
    when(courseQuery.retrieveCohortContext(any(), any(), anyInt(), anyBoolean(), any())).thenReturn(List.of());

    var result = retrieval.retrieve(COURSE, ACTOR, "¿qué es una pila?", Set.of(UUID.randomUUID()),
        Set.of(OWN_SOURCE), POLICY);

    assertThat(result.evidence()).isEmpty();
    assertThat(result.nearby()).isEmpty();
  }

  @Test
  void fragmentsThatDoNotReachThePolicyAreOfferedAsNearby() {
    UUID courseDoc = UUID.randomUUID();
    when(courseQuery.retrieveCohortContext(any(), any(), anyInt(), anyBoolean(), any()))
        .thenReturn(List.of(chunk(courseDoc, "Una pila es LIFO.", 0.3)));

    var result = retrieval.retrieve(COURSE, ACTOR, "¿qué es una pila?", Set.of(courseDoc), Set.of(), POLICY);

    assertThat(result.evidence()).isEmpty();
    assertThat(result.nearby()).extracting(DocumentChunk::documentId).containsExactly(courseDoc);
  }

  @Test
  void withNoChosenCourseMaterialOnlyTheOwnSourcesAreSearched() {
    when(ownSearch.search(any(), any(), any(float[].class), anyInt(), any(), any()))
        .thenReturn(List.of(chunk(OWN_SOURCE, "Mi resumen de pilas.", 0.9)));

    var result = retrieval.retrieve(COURSE, ACTOR, "¿qué es una pila?", Set.of(), Set.of(OWN_SOURCE), POLICY);

    assertThat(result.evidence()).extracting(DocumentChunk::documentId).containsExactly(OWN_SOURCE);
    verify(courseQuery, never()).retrieveCohortContext(any(), any(), anyInt(), anyBoolean(), any());
  }
}
