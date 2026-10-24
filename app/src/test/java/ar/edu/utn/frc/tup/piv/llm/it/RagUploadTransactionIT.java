package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.IdempotencyRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EmbeddingInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.PageClassificationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagIngestionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQualityService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DiagramDetectionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectStoragePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.OcrPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageClassifier;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TableExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Persistencia real con extracción/proveedor controlados, no E2E desplegada. */
class RagUploadTransactionIT extends AbstractIntegrationIT {
  @Autowired private RagDocumentRepository documents;
  @Autowired private IdempotencyRepository idempotency;
  @Autowired private PlatformTransactionManager manager;

  @Test
  void providerRunsOutsideTransactionAndCommittedResultReplays() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var actor = CallerIdentity.ofUser(UUID.randomUUID(), "upload-phases", null);
    var vectors = mock(VectorStorePort.class);
    var service = service(vectors);
    var first = service.upload(cohort, "fixture.pdf", pdf(), key, actor);
    assertThat(count(cohort)).isEqualTo(1);
    assertThat(service.upload(cohort, "fixture.pdf", pdf(), key, actor).id()).isEqualTo(first.id());
    assertThat(count(cohort)).isEqualTo(1);
    jdbc.update("delete from llm.rag_documents where id = ?", first.id());
  }

  @Test
  void failedFinalIndexingRollsBackDocumentButPreservesUncertainClaim() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var actor = CallerIdentity.ofUser(UUID.randomUUID(), "upload-phases", null);
    var vectors = mock(VectorStorePort.class);
    doThrow(new IllegalStateException("synthetic index failure")).when(vectors).indexChunks(any(), anyList(), anyList());
    var service = service(vectors);
    assertThatThrownBy(() -> service.upload(cohort, "fixture.pdf", pdf(), key, actor))
        .isInstanceOf(IllegalStateException.class);
    assertThat(count(cohort)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.idempotency_requests where idempotency_key = ?"
        + " and response_body is null", Integer.class, key)).isEqualTo(1);
    assertThatThrownBy(() -> service.upload(cohort, "fixture.pdf", pdf(), key, actor))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class);
  }

  @Test
  void aQualityRejectionReleasesTheKeyAndTheRetryGetsTheSameRejection() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var actor = CallerIdentity.ofUser(UUID.randomUUID(), "upload-phases", null);
    // El umbral se evalúa antes de pagar embeddings: el rechazo es definitivo.
    RagQualityService quality = mock(RagQualityService.class, invocation -> {
      if ("assess".equals(invocation.getMethod().getName())) {
        throw new IngestionQualityBelowThresholdException(mock(QualityReport.class), List.of("MIN_CHARS"));
      }
      return RETURNS_DEFAULTS.answer(invocation);
    });
    var service = service(mock(VectorStorePort.class), extraction(), quality);

    assertThatThrownBy(() -> service.upload(cohort, "fixture.pdf", pdf(), key, actor))
        .isInstanceOf(IngestionQualityBelowThresholdException.class);
    assertThat(pending(key)).isZero();
    // Sin liberar, el reintento recibiría "en curso" en vez del rechazo.
    assertThatThrownBy(() -> service.upload(cohort, "fixture.pdf", pdf(), key, actor))
        .isInstanceOf(IngestionQualityBelowThresholdException.class);
    assertThat(count(cohort)).isZero();
  }

  @Test
  void aDamagedFileReleasesTheKey() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    var actor = CallerIdentity.ofUser(UUID.randomUUID(), "upload-phases", null);
    var extraction = mock(DocumentExtractionPort.class);
    when(extraction.extractTextWithPages(any())).thenThrow(new IOException("damaged"));
    var service = service(mock(VectorStorePort.class), extraction, mock(RagQualityService.class));

    assertThatThrownBy(() -> service.upload(cohort, "fixture.pdf", pdf(), key, actor))
        .isInstanceOfSatisfying(CodedException.class,
            coded -> assertThat(coded.code()).isEqualTo(CatalogCodes.LLM_RAG_INVALID_SOURCE_FILE));
    assertThat(pending(key)).isZero();
  }

  private RagIngestionService service(VectorStorePort vectors) throws Exception {
    return service(vectors, extraction(), mock(RagQualityService.class));
  }

  private DocumentExtractionPort extraction() throws Exception {
    var extraction = mock(DocumentExtractionPort.class);
    String text = "Material de árboles, rotaciones y algoritmos. ".repeat(15);
    when(extraction.extractTextWithPages(any())).thenReturn(
        new ExtractedDocument(1, List.of(new ExtractedPage(1, text)), text));
    return extraction;
  }

  private int pending(UUID key) {
    return jdbc.queryForObject("select count(*) from llm.idempotency_requests where idempotency_key = ?"
        + " and response_body is null", Integer.class, key);
  }

  private RagIngestionService service(VectorStorePort vectors, DocumentExtractionPort extraction,
      RagQualityService quality) {
    var embedding = mock(EmbeddingInvocationService.class);
    when(embedding.embedBatch(anyList(), any())).thenAnswer(invocation -> {
      assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
      return List.of();
    });
    return new RagIngestionService(
        new RagIngestionService.DocumentProcessing(extraction, mock(DiagramDetectionPort.class),
            mock(TableExtractionPort.class), mock(OcrPort.class), mock(ObjectStoragePort.class)),
        new RagIngestionService.Indexing(vectors, documents, embedding, new TextChunker(100, 0, 10),
            new PageClassificationService(new PageClassifier(0.15, 0.30)), quality),
        new RagIngestionService.IdempotentUpload(idempotency, json),
        new RagIngestionService.Limits(1_000_000L, 5000L, 300_000L), null, manager);
  }

  private int count(UUID cohort) {
    return jdbc.queryForObject("select count(*) from llm.rag_documents where course_cohort_id = ?", Integer.class, cohort);
  }

  private byte[] pdf() {
    return "%PDF-1.7\nfixture".getBytes(StandardCharsets.UTF_8);
  }
}
