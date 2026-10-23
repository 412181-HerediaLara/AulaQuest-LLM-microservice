package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.InProcessEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.application.service.PageClassificationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQualityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * AC-4 / AC-7 / AC-3: upload sincrónico e indexDiagram sin IA lanzan CourseAiDisabledException
 * (-> 409) sin embedder; con AI_ENABLED abren AiCallScope con la cohorte.
 */
class RagIngestionServiceAiDisabledTest {

  private final UUID cohort = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final CallerIdentity actor =
      new CallerIdentity("practice-service", userId, null, null);

  private DocumentExtractionPort textExtractor;
  private DiagramDetectionPort diagramDetector;
  private VectorStorePort vectorStore;
  private RagDocumentRepository documents;
  private EmbeddingInvocationService embeddings;
  private IdempotencyRepository idempotency;

  @BeforeEach
  void setUp() {
    textExtractor = mock(DocumentExtractionPort.class);
    diagramDetector = mock(DiagramDetectionPort.class);
    vectorStore = mock(VectorStorePort.class);
    documents = mock(RagDocumentRepository.class);
    embeddings = mock(EmbeddingInvocationService.class);
    idempotency = mock(IdempotencyRepository.class);

    when(idempotency.replay(anyString(), any(), any(), anyString())).thenReturn(Optional.empty());
    when(documents.save(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(diagramDetector.detectImages(any())).thenReturn(List.of());
  }

  private RagIngestionService buildService(CourseAiGuard guard) {
    return new RagIngestionService(
        new RagIngestionService.DocumentProcessing(
            textExtractor,
            diagramDetector,
            mock(TableExtractionPort.class),
            mock(OcrPort.class),
            mock(ObjectStoragePort.class)),
        new RagIngestionService.Indexing(
            vectorStore,
            documents,
            embeddings,
            new TextChunker(1000, 200, 100),
            new PageClassificationService(new PageClassifier(0.15, 0.30)),
            mock(RagQualityService.class)),
        new RagIngestionService.IdempotentUpload(
            idempotency, new ObjectMapper().findAndRegisterModules()),
        new RagIngestionService.Limits(26_214_400L, 8000L, 300_000L),
        guard);
  }

  private static byte[] fakePdf(String contenido) {
    return ("%PDF-1.7\n" + contenido).getBytes(StandardCharsets.UTF_8);
  }

  @Test
  void uploadLanzaCourseAiDisabledExceptionConNoAi() throws Exception {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);
    RagIngestionService service = buildService(guard);

    assertThatThrownBy(
            () ->
                service.upload(
                    cohort, "doc.pdf", fakePdf("contenido"), UUID.randomUUID(), actor))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(cohort);
          assertThat(e.domain()).isEqualTo(AiCallDomain.RAG);
        });

    verify(textExtractor, never()).extractTextWithPages(any());
    verify(embeddings, never()).embedBatch(anyList(), any());
    verify(documents, never()).save(any(), any());
  }

  @Test
  void uploadLanzaCourseAiDisabledExceptionConUnknown() throws Exception {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.UNKNOWN);
    RagIngestionService service = buildService(guard);

    assertThatThrownBy(
            () ->
                service.upload(
                    cohort, "doc.pdf", fakePdf("contenido"), UUID.randomUUID(), actor))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(cohort);
          assertThat(e.domain()).isEqualTo(AiCallDomain.RAG);
        });

    verify(textExtractor, never()).extractTextWithPages(any());
    verify(embeddings, never()).embedBatch(anyList(), any());
    verify(documents, never()).save(any(), any());
  }

  @Test
  void uploadConAiEnabledAbreAiCallScopeYProcesaDocumento() throws Exception {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.AI_ENABLED);
    RagIngestionService service = buildService(guard);

    String pageText =
        "Texto de prueba suficientemente largo para superar el umbral de fragmentación de "
            + "TextChunker sin descartarlo por ser demasiado corto y permitir indexado completo.";
    when(textExtractor.extractTextWithPages(any()))
        .thenReturn(new ExtractedDocument(1, List.of(new ExtractedPage(1, pageText)), pageText));

    AtomicReference<UUID> observedCohort = new AtomicReference<>();
    AtomicReference<AiCallDomain> observedDomain = new AtomicReference<>();
    when(embeddings.embedBatch(anyList(), any()))
        .thenAnswer(invocation -> {
          observedCohort.set(AiCallScope.current().courseCohortId());
          observedDomain.set(AiCallScope.current().domain());
          return List.of(new EmbeddingResult(new float[768], "fake", "fake-model"));
        });

    RagDocument result =
        service.upload(cohort, "doc.pdf", fakePdf("contenido"), UUID.randomUUID(), actor);

    assertThat(result).isNotNull();
    assertThat(result.courseCohortId()).isEqualTo(cohort);
    assertThat(observedCohort.get()).isEqualTo(cohort);
    assertThat(observedDomain.get()).isEqualTo(AiCallDomain.RAG);
    verify(embeddings).embedBatch(anyList(), any());
  }

  @Test
  void indexDiagramLanzaCourseAiDisabledExceptionConNoAi() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.NO_AI);
    RagIngestionService service = buildService(guard);

    UUID docId = UUID.randomUUID();
    RagDocument doc =
        new RagDocument(
            new RagDocument.Identity(docId, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("doc.pdf", 100, 1, 1, "p"),
            new RagDocument.Lifecycle(true));
    when(documents.findById(docId)).thenReturn(Optional.of(doc));

    assertThatThrownBy(() -> service.indexDiagram(docId, DiagramDecodeResult.vacio(1)))
        .isInstanceOf(CourseAiDisabledException.class)
        .satisfies(ex -> {
          CourseAiDisabledException e = (CourseAiDisabledException) ex;
          assertThat(e.courseCohortId()).isEqualTo(cohort);
          assertThat(e.domain()).isEqualTo(AiCallDomain.RAG);
        });

    verify(embeddings, never()).embed(anyString(), any());
  }

  @Test
  void indexDiagramLanzaCourseAiDisabledExceptionConUnknown() {
    CourseAiGuard guard = new CourseAiGuard(id -> CourseAiMode.UNKNOWN);
    RagIngestionService service = buildService(guard);

    UUID docId = UUID.randomUUID();
    RagDocument doc =
        new RagDocument(
            new RagDocument.Identity(docId, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("doc.pdf", 100, 1, 1, "p"),
            new RagDocument.Lifecycle(true));
    when(documents.findById(docId)).thenReturn(Optional.of(doc));

    assertThatThrownBy(() -> service.indexDiagram(docId, DiagramDecodeResult.vacio(1)))
        .isInstanceOf(CourseAiDisabledException.class);

    verify(embeddings, never()).embed(anyString(), any());
  }

  @Test
  void indexDiagramSinIaConEmbeddingsLocalesIndexa() {
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(cohort)).thenReturn(true);
    RagIngestionService service = buildService(
        new CourseAiGuard(id -> CourseAiMode.NO_AI, id -> CalibrationPermission.DENIED, inProcess));

    UUID docId = UUID.randomUUID();
    RagDocument doc =
        new RagDocument(
            new RagDocument.Identity(docId, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("doc.pdf", 100, 1, 1, "p"),
            new RagDocument.Lifecycle(true));
    when(documents.findById(docId)).thenReturn(Optional.of(doc));
    when(embeddings.embed(anyString(), any()))
        .thenReturn(new EmbeddingResult(new float[768], InProcessEmbeddings.PROVIDER, "e5"));

    service.indexDiagram(docId, DiagramDecodeResult.vacio(1));

    verify(embeddings).embed(anyString(), any());
    verify(vectorStore).addChunk(any(), any());
  }

  @Test
  void uploadSinIaConEmbeddingsLocalesIndexa() throws Exception {
    InProcessEmbeddings inProcess = mock(InProcessEmbeddings.class);
    when(inProcess.forCourse(cohort)).thenReturn(true);
    RagIngestionService service = buildService(
        new CourseAiGuard(id -> CourseAiMode.NO_AI, id -> CalibrationPermission.DENIED, inProcess));
    String pageText =
        "Texto de prueba suficientemente largo para superar el umbral de fragmentación de "
            + "TextChunker sin descartarlo por ser demasiado corto y permitir indexado completo.";
    when(textExtractor.extractTextWithPages(any()))
        .thenReturn(new ExtractedDocument(1, List.of(new ExtractedPage(1, pageText)), pageText));
    when(embeddings.embedBatch(anyList(), any()))
        .thenReturn(List.of(new EmbeddingResult(new float[768], InProcessEmbeddings.PROVIDER, "e5")));

    RagDocument result =
        service.upload(cohort, "doc.pdf", fakePdf("contenido"), UUID.randomUUID(), actor);

    assertThat(result.courseCohortId()).isEqualTo(cohort);
    verify(embeddings).embedBatch(anyList(), any());
  }
}
