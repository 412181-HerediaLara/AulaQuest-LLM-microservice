package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDecodeResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedTable;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractionRoute;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ImageDetection;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * AC-3: las llamadas de visión y embedding en RagVisualIndexer abren AiCallScope con la cohorte.
 */
class RagVisualIndexerScopeTest {

  private final UUID cohort = UUID.randomUUID();
  private final UUID documentId = UUID.randomUUID();

  private DiagramDetectionPort diagramDetector;
  private EmbeddingInvocationService embeddings;
  private TableExtractionPort tableExtraction;
  private OcrPort ocr;
  private ObjectStoragePort objectStorage;
  private RagVisualIndexer indexer;

  @BeforeEach
  void setUp() {
    diagramDetector = mock(DiagramDetectionPort.class);
    embeddings = mock(EmbeddingInvocationService.class);
    tableExtraction = mock(TableExtractionPort.class);
    ocr = mock(OcrPort.class);
    objectStorage = mock(ObjectStoragePort.class);

    when(ocr.isEnabled()).thenReturn(true);
    when(ocr.available()).thenReturn(true);

    indexer =
        new RagVisualIndexer(
            new RagVisualIndexer.Ports(
                diagramDetector, embeddings, tableExtraction, ocr, objectStorage),
            new TextChunker(1000, 200, 100),
            new RagVisualIndexer.Timeouts(Duration.ofSeconds(8), Duration.ofSeconds(60)),
            new RagMetrics());
  }

  @Test
  void appendDiagramChunksAbreAiCallScopeConCohorte() {
    AtomicReference<UUID> observedCohort = new AtomicReference<>();
    AtomicReference<AiCallDomain> observedDomain = new AtomicReference<>();

    when(diagramDetector.detectImages(any()))
        .thenAnswer(invocation -> {
          observedCohort.set(AiCallScope.current().courseCohortId());
          observedDomain.set(AiCallScope.current().domain());
          return List.of(new ImageDetection(0, 1, new ImageDetection.Size(100, 100), "png", "data", "hint"));
        });
    when(diagramDetector.decodeDiagram(any(), anyInt()))
        .thenReturn(DiagramDecodeResult.vacio(1));

    indexer.appendDiagramChunks(cohort, documentId, "test.pdf", new byte[] {1, 2}, new ArrayList<>());

    assertThat(observedCohort.get()).isEqualTo(cohort);
    assertThat(observedDomain.get()).isEqualTo(AiCallDomain.RAG);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void appendTableChunksAbreAiCallScopeConCohorte() {
    AtomicReference<UUID> observedCohort = new AtomicReference<>();
    AtomicReference<AiCallDomain> observedDomain = new AtomicReference<>();

    when(tableExtraction.extract(any()))
        .thenAnswer(invocation -> {
          observedCohort.set(AiCallScope.current().courseCohortId());
          observedDomain.set(AiCallScope.current().domain());
          return List.of(new ExtractedTable(1, List.of(List.of("a", "b")), "| a | b |"));
        });

    indexer.appendTableChunks(cohort, documentId, "test.pdf", new byte[] {1, 2}, new ArrayList<>());

    assertThat(observedCohort.get()).isEqualTo(cohort);
    assertThat(observedDomain.get()).isEqualTo(AiCallDomain.RAG);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void appendOcrChunksAbreAiCallScopeConCohorte() {
    AtomicReference<UUID> observedCohort = new AtomicReference<>();
    AtomicReference<AiCallDomain> observedDomain = new AtomicReference<>();

    when(ocr.recognize(any(), anyInt(), any()))
        .thenAnswer(invocation -> {
          observedCohort.set(AiCallScope.current().courseCohortId());
          observedDomain.set(AiCallScope.current().domain());
          return Optional.of("texto ocr reconocido");
        });

    RagVisualIndexer.Source source = new RagVisualIndexer.Source(cohort, documentId, "test.pdf");
    List<RagPage> pages =
        List.of(new RagPage(1, PageType.SCANNED_TEXT, ExtractionRoute.OCR, 100, 0.05));

    indexer.appendOcrChunks(source, new byte[] {1, 2}, pages, new ArrayList<>());

    assertThat(observedCohort.get()).isEqualTo(cohort);
    assertThat(observedDomain.get()).isEqualTo(AiCallDomain.RAG);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void embedSafelyConCohorteAbreAiCallScopeConCohorte() {
    AtomicReference<UUID> observedCohort = new AtomicReference<>();
    AtomicReference<AiCallDomain> observedDomain = new AtomicReference<>();

    when(embeddings.embed(anyString(), any()))
        .thenAnswer(invocation -> {
          observedCohort.set(AiCallScope.current().courseCohortId());
          observedDomain.set(AiCallScope.current().domain());
          return new EmbeddingResult(new float[768], "provider", "model");
        });

    EmbeddingResult result = indexer.embedSafely(cohort, "contenido visual");

    assertThat(result).isNotNull();
    assertThat(observedCohort.get()).isEqualTo(cohort);
    assertThat(observedDomain.get()).isEqualTo(AiCallDomain.RAG);
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }
}
