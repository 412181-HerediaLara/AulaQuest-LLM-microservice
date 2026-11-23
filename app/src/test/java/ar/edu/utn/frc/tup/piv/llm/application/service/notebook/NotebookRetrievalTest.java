package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookChunkSearchPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.RagQueryService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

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
    when(courseQuery.retrieveCohortContextBalanced(eq(COURSE), eq("¿qué es una pila?"), anyInt(), anyInt(),
        eq(true), eq(Set.of(courseDoc)))).thenReturn(List.of(chunk(courseDoc, "Una pila es LIFO.", 0.9)));
    when(ownSearch.search(any())).thenReturn(List.of(chunk(OWN_SOURCE, "Mi resumen de pilas.", 0.8)));

    var result = retrieval.retrieve(new NotebookRetrieval.Query(COURSE, ACTOR,
        "¿qué es una pila?", Set.of(courseDoc), Set.of(OWN_SOURCE)), POLICY);

    assertThat(result.evidence()).extracting(DocumentChunk::documentId)
        .containsExactlyInAnyOrder(courseDoc, OWN_SOURCE);
    assertThat(result.nearby()).isEmpty();
  }

  @Test
  void withoutChosenOwnSourcesTheQuestionIsNotVectorizedForThem() {
    UUID courseDoc = UUID.randomUUID();
    when(courseQuery.retrieveCohortContextBalanced(any(), any(), anyInt(), anyInt(), anyBoolean(), any()))
        .thenReturn(List.of(chunk(courseDoc, "Una pila es LIFO.", 0.9)));

    var result = retrieval.retrieve(new NotebookRetrieval.Query(COURSE, ACTOR, "¿qué es una pila?",
        Set.of(courseDoc), Set.of()), POLICY);

    assertThat(result.evidence()).hasSize(1);
    verify(embeddings, never()).embed(any(), any(Duration.class));
    verify(ownSearch, never()).search(any());
  }

  @Test
  void withoutAnyCandidateThereIsNothingToAnswerWith() {
    when(courseQuery.retrieveCohortContextBalanced(any(), any(), anyInt(), anyInt(), anyBoolean(), any())).thenReturn(List.of());

    var result = retrieval.retrieve(new NotebookRetrieval.Query(COURSE, ACTOR, "¿qué es una pila?", Set.of(UUID.randomUUID()),
        Set.of(OWN_SOURCE)), POLICY);

    assertThat(result.evidence()).isEmpty();
    assertThat(result.nearby()).isEmpty();
  }

  @Test
  void fragmentsThatDoNotReachThePolicyAreOfferedAsNearby() {
    UUID courseDoc = UUID.randomUUID();
    when(courseQuery.retrieveCohortContextBalanced(any(), any(), anyInt(), anyInt(), anyBoolean(), any()))
        .thenReturn(List.of(chunk(courseDoc, "Una pila es LIFO.", 0.3)));

    var result = retrieval.retrieve(new NotebookRetrieval.Query(COURSE, ACTOR, "¿qué es una pila?", Set.of(courseDoc), Set.of()), POLICY);

    assertThat(result.evidence()).isEmpty();
    assertThat(result.nearby()).extracting(DocumentChunk::documentId).containsExactly(courseDoc);
  }

  @Test
  void withNoChosenCourseMaterialOnlyTheOwnSourcesAreSearched() {
    when(ownSearch.search(any()))
        .thenReturn(List.of(chunk(OWN_SOURCE, "Mi resumen de pilas.", 0.9)));

    var result = retrieval.retrieve(new NotebookRetrieval.Query(COURSE, ACTOR, "¿qué es una pila?", Set.of(), Set.of(OWN_SOURCE)), POLICY);

    assertThat(result.evidence()).extracting(DocumentChunk::documentId).containsExactly(OWN_SOURCE);
    verify(courseQuery, never()).retrieveCohortContextBalanced(any(), any(), anyInt(), anyInt(), anyBoolean(), any());
  }

  // SDD 23: el incidente de «Observabilidad y Arquitectura de Despliegue».
  @Test
  void eachChosenCourseSourceReachesTheModelEvenIfAnotherDominates() {
    UUID observability = UUID.randomUUID();
    UUID deployment = UUID.randomUUID();
    List<DocumentChunk> candidates = new ArrayList<>();
    for (int i = 0; i < 10; i++) {
      candidates.add(chunk(observability, "Observabilidad: métricas, logs y trazas.", 0.90 - i * 0.001));
    }
    candidates.add(chunk(deployment, "Despliegue: canary y blue-green.", 0.82));
    when(courseQuery.retrieveCohortContextBalanced(any(), any(), anyInt(), anyInt(), anyBoolean(), any()))
        .thenReturn(candidates);

    var result = retrieval.retrieve(new NotebookRetrieval.Query(COURSE, ACTOR, "resumen de ambos temas",
        Set.of(observability, deployment), Set.of()), POLICY);

    assertThat(result.evidence()).extracting(DocumentChunk::documentId).contains(observability, deployment);
    verify(courseQuery).retrieveCohortContextBalanced(eq(COURSE), eq("resumen de ambos temas"), eq(12),
        eq(NotebookRetrieval.DEFAULT_PER_SOURCE_CANDIDATES), eq(true), eq(Set.of(observability, deployment)));
  }

  @Test
  void withoutSupportTheNearbyAlternateTheSources() {
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    when(courseQuery.retrieveCohortContextBalanced(any(), any(), anyInt(), anyInt(), anyBoolean(), any()))
        .thenReturn(List.of(chunk(first, "Uno.", 0.40), chunk(first, "Dos.", 0.39), chunk(first, "Tres.", 0.38),
            chunk(second, "Otro.", 0.20)));

    var result = retrieval.retrieve(new NotebookRetrieval.Query(COURSE, ACTOR, "¿qué es una pila?",
        Set.of(first, second), Set.of()), POLICY);

    assertThat(result.evidence()).isEmpty();
    assertThat(result.nearby()).extracting(DocumentChunk::documentId).startsWith(first, second);
  }

  @Test
  void severalOwnSourcesAreAlsoSearchedOneByOneWithTheSameVector() {
    UUID otherOwn = UUID.randomUUID();
    when(ownSearch.search(any())).thenReturn(List.of(chunk(OWN_SOURCE, "Mi resumen de pilas.", 0.9)));

    var result = retrieval.retrieve(new NotebookRetrieval.Query(COURSE, ACTOR, "¿qué es una pila?", Set.of(),
        Set.of(OWN_SOURCE, otherOwn)), POLICY);

    assertThat(result.evidence()).hasSize(1);
    verify(embeddings, times(1)).embed(any(), any(Duration.class));
    ArgumentCaptor<NotebookChunkSearchPort.Query> queries = ArgumentCaptor.forClass(NotebookChunkSearchPort.Query.class);
    verify(ownSearch, times(3)).search(queries.capture());
    assertThat(queries.getAllValues()).extracting(NotebookChunkSearchPort.Query::allowedSources)
        .containsExactlyInAnyOrder(Set.of(OWN_SOURCE, otherOwn), Set.of(OWN_SOURCE), Set.of(otherOwn));
  }

  @Test
  void withoutPerSourceCandidatesOnlyTheGlobalSearchRuns() {
    var plain = new NotebookRetrieval(courseQuery, ownSearch, embeddings, new NotebookRetrieval.Balance(2, 0, 16));
    when(ownSearch.search(any())).thenReturn(List.of());

    plain.retrieve(new NotebookRetrieval.Query(COURSE, ACTOR, "¿qué es una pila?", Set.of(),
        Set.of(OWN_SOURCE, UUID.randomUUID())), POLICY);

    verify(ownSearch, times(1)).search(any());
  }

  @Test
  void theTurnLeavesATraceWithCountsPerSourceAndNoContent() {
    UUID courseDoc = UUID.randomUUID();
    when(courseQuery.retrieveCohortContextBalanced(any(), any(), anyInt(), anyInt(), anyBoolean(), any()))
        .thenReturn(List.of(chunk(courseDoc, "Contenido privado del PDF.", 0.9)));
    Logger logger = (Logger) LoggerFactory.getLogger(NotebookRetrieval.class);
    ListAppender<ILoggingEvent> appender = new ListAppender<>();
    appender.start();
    logger.addAppender(appender);
    try {
      retrieval.retrieve(new NotebookRetrieval.Query(COURSE, ACTOR, "pregunta secreta", Set.of(courseDoc),
          Set.of()), POLICY);
    } finally {
      logger.detachAppender(appender);
    }

    assertThat(appender.list).singleElement().satisfies(event -> {
      assertThat(event.getFormattedMessage()).contains("evidencia=1", "respaldo=true", "presupuesto=" + POLICY.topK(),
          courseDoc + "=1")
          .doesNotContain("Contenido privado", "pregunta secreta");
    });
  }
}
