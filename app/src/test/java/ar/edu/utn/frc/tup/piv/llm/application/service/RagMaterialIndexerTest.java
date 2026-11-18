package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort.MaterialMetadata;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.TextChunker;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;

/** Detección de re-ingesta idéntica e ingesta pasiva (Tarea #4605, CA2). Vive en
 * este paquete porque {@link RagVisualIndexer} no es público. */
class RagMaterialIndexerTest {
  private final VectorStorePort vectorStore = mock(VectorStorePort.class);
  private final RagDocumentRepository documents = mock(RagDocumentRepository.class);
  private final RagIngestionJobRepository jobs = mock(RagIngestionJobRepository.class);
  private final PageClassificationService pageClassification =
      mock(PageClassificationService.class);
  private final RagQualityService quality = mock(RagQualityService.class);
  private final EmbeddingInvocationService embeddings = mock(EmbeddingInvocationService.class);
  private final RagVisualIndexer visualIndexer = mock(RagVisualIndexer.class);
  private final PlatformTransactionManager transactionManager =
      mock(PlatformTransactionManager.class);
  private final RagMaterialIndexer indexer =
      new RagMaterialIndexer(
          new RagMaterialIndexer.Stores(
              vectorStore, documents, jobs, pageClassification, quality),
          embeddings,
          new TextChunker(1000, 200, 1),
          visualIndexer,
          transactionManager,
          8000L);

  @org.junit.jupiter.api.BeforeEach
  void ownsClaimByDefault() {
    when(jobs.lockClaim(any())).thenReturn(true);
  }

  @Test
  void staleClaimCannotReuseAnActiveVersion() {
    var job = job(SourceType.LINK, "https://example.com", 1);
    when(jobs.lockClaim(job)).thenReturn(false);
    assertThatThrownBy(() -> indexer.ingestText(job, List.of(new ExtractedPage(1, "texto"))))
        .isInstanceOf(RagMaterialIndexer.MaterialRemovedException.class);
    verify(documents, never()).linkMaterial(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean(), any());
    verify(embeddings, never()).embedBatch(anyList(), any());
  }

  private RagIngestionJob job(SourceType sourceType, String url, int version) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source("cnt-1", sourceType, url, null, version, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 1, null, null));
  }

  private RagDocument existing(RagIngestionJob job, int chunkCount) {
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), job.courseCohortId(), OffsetDateTime.now()),
        new RagDocument.Metadata("m.pdf", 10, 1, chunkCount, "preview"),
        new RagDocument.Lifecycle(false));
  }

  @Test
  void embeddingEachMaterialUsesItsCourseWithoutInheritingTheCallersStudent() {
    var caller = new AiCallAttribution(AiCallDomain.TUTOR, UUID.randomUUID(), UUID.randomUUID());
    var materials = List.of(job(SourceType.LINK, "http://example.com/one", 1),
        job(SourceType.LINK, "http://example.com/two", 1));
    for (RagIngestionJob material : materials) {
      stubFullIngestion(material, false);
    }
    var courses = materials.stream().map(RagIngestionJob::courseCohortId).iterator();
    when(embeddings.embedBatch(anyList(), any())).thenAnswer(invocation -> {
      assertThat(AiCallScope.current())
          .isEqualTo(new AiCallAttribution(AiCallDomain.RAG, courses.next(), null));
      return List.of(new EmbeddingResult(new float[768], "m", "d"));
    });
    for (RagIngestionJob material : materials) {
      AiCallScope.with(caller, () -> {
        indexer.ingestText(material, List.of(new ExtractedPage(1, "contenido del curso")));
        assertThat(AiCallScope.current()).isEqualTo(caller);
        return null;
      });
      assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
    }
    assertThat(courses.hasNext()).isFalse();
  }

  @Test
  void reIngestingAnIdenticalFileReturnsTheExistingVersionWithoutReprocessing() {
    RagIngestionJob job = job(SourceType.FILE, "http://example.com/f.pdf", 2);
    byte[] bytes = "%PDF-1.7 mismo contenido".getBytes(StandardCharsets.UTF_8);
    String hash = sha256(bytes);
    RagDocument alreadyIndexed = existing(job, 2);
    when(documents.activeVersion(job.courseCohortId(), job.contentId()))
        .thenReturn(Optional.empty());
    when(documents.findNotRetiredByCourseAndHash(job.courseCohortId(), hash))
        .thenReturn(Optional.of(alreadyIndexed));

    RagDocument result = indexer.ingestText(job, List.of(new ExtractedPage(1, "texto")), bytes)
        .document();

    assertThat(result).isSameAs(alreadyIndexed);
    verify(documents, never()).saveMaterial(any(), any(), any());
    verify(vectorStore, never()).indexChunks(any(), anyList(), anyList());
    verify(embeddings, never()).embedBatch(anyList(), any());
  }

  @Test
  void reusingIdenticalContentDoesNotWriteUnitOrTopic() {
    // Contrato 1.6.0: unit y topic quedaron deprecated y no se aplican al RAG.
    RagIngestionJob job = jobWithMetadata("Pradera.pdf", "Unidad I", "Pradera");
    byte[] bytes = "%PDF-1.7 mismo contenido".getBytes(StandardCharsets.UTF_8);
    String hash = sha256(bytes);
    RagDocument alreadyIndexed = existing(job, 2);
    when(documents.activeVersion(job.courseCohortId(), job.contentId()))
        .thenReturn(Optional.empty());
    when(documents.findNotRetiredByCourseAndHash(job.courseCohortId(), hash))
        .thenReturn(Optional.of(alreadyIndexed));

    indexer.ingestText(job, List.of(new ExtractedPage(1, "texto")), bytes);

    verify(documents)
        .switchActiveDocument(
            job.courseCohortId(),
            job.contentId(),
            alreadyIndexed.id(),
            new MaterialMetadata("Pradera.pdf", null, null));
    verify(embeddings, never()).embedBatch(anyList(), any());
  }

  private RagIngestionJob jobWithMetadata(String fileName, String unit, String topic) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source(
            "cnt-1",
            SourceType.FILE,
            "http://example.com/f.pdf",
            null,
            2,
            null,
            null,
            null,
            null,
            fileName,
            null,
            unit,
            topic,
            null, null, null, null, null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 1, null, null));
  }

  @Test
  void reIngestingIdenticalWebTextReturnsTheExistingVersionWithoutReprocessing() {
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 2);
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, "material web"));
    String hash = sha256("material web".getBytes(StandardCharsets.UTF_8));
    RagDocument alreadyIndexed = existing(job, 1);
    when(documents.activeVersion(job.courseCohortId(), job.contentId()))
        .thenReturn(Optional.empty());
    when(documents.findNotRetiredByCourseAndHash(job.courseCohortId(), hash))
        .thenReturn(Optional.of(alreadyIndexed));

    RagDocument result = indexer.ingestText(job, pages).document();

    assertThat(result).isSameAs(alreadyIndexed);
    verify(documents, never()).saveMaterial(any(), any(), any());
    verify(embeddings, never()).embedBatch(anyList(), any());
  }

  @Test
  void reusingIdenticalContentReportsTheJobsVersionNotTheStoredOne() {
    // #7611: Cursos republica v2 con el mismo contenido que la v1 ya indexada. El
    // evento debe declarar v2 (la versión que Cursos espera), no la v1 guardada.
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 2);
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, "material web"));
    String hash = sha256("material web".getBytes(StandardCharsets.UTF_8));
    RagDocument storedV1 = existing(job, 5);
    when(documents.activeVersion(job.courseCohortId(), job.contentId()))
        .thenReturn(Optional.empty());
    when(documents.findNotRetiredByCourseAndHash(job.courseCohortId(), hash))
        .thenReturn(Optional.of(storedV1));

    RagMaterialIndexer.Indexed result = indexer.ingestText(job, pages, null);

    assertThat(result.document()).isSameAs(storedV1);
    assertThat(result.reportedVersion()).isEqualTo(2);
  }

  @Test
  void aJobSupersededByANewerActiveVersionReportsTheActiveVersion() {
    // #7611: el job v1 llega cuando la v2 ya está activa: la v1 no se indexa y el
    // evento declara la v2 (lo que sí está indexado), no la v1 del job.
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 1);
    RagDocument activeV2 =
        new RagDocument(
            new RagDocument.Identity(
                UUID.randomUUID(), job.courseCohortId(), OffsetDateTime.now()),
            new RagDocument.Metadata("m.pdf", 10, 1, 4, "preview", "LINK", 2, job.contentId()),
            new RagDocument.Lifecycle(true));
    when(documents.activeVersion(job.courseCohortId(), job.contentId()))
        .thenReturn(Optional.of(2));
    when(documents.findActiveByContent(job.courseCohortId(), job.contentId()))
        .thenReturn(List.of(activeV2));

    RagMaterialIndexer.Indexed result =
        indexer.ingestText(job, List.of(new ExtractedPage(1, "material v1")), null);

    assertThat(result.document()).isSameAs(activeV2);
    assertThat(result.reportedVersion()).isEqualTo(2);
    verify(documents, never()).saveMaterial(any(), any(), any());
  }

  @Test
  void supersededJobDoesNotChangeTheActiveDocumentsLanguage() {
    MaterialIndexPort materialIndex = mock(MaterialIndexPort.class);
    RagMaterialIndexer withIndex = new RagMaterialIndexer(
        new RagMaterialIndexer.Stores(materialIndex, documents, jobs,
            new RagMaterialIndexer.Writers(pageClassification, quality, null)),
        embeddings, new TextChunker(1000, 200, 1), visualIndexer, transactionManager, 8000L);
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 1);
    RagDocument activeV2 = new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), job.courseCohortId(), OffsetDateTime.now()),
        new RagDocument.Metadata("m.pdf", 10, 1, 4, "preview", "LINK", 2, job.contentId()),
        new RagDocument.Lifecycle(true));
    when(documents.activeVersion(job.courseCohortId(), job.contentId())).thenReturn(Optional.of(2));
    when(documents.findActiveByContent(job.courseCohortId(), job.contentId()))
        .thenReturn(List.of(activeV2));

    RagMaterialIndexer.Indexed result =
        withIndex.ingestText(job, List.of(new ExtractedPage(1, "material v1")), null);

    assertThat(result.document()).isSameAs(activeV2);
    assertThat(result.reportedVersion()).isEqualTo(2);
    verify(materialIndex, never()).setLexicalLanguage(any(), any());
  }

  @Test
  void asyncIngestionAttributesEmbeddingsToTheRagScopeOfTheJob() {
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 1);
    List<ExtractedPage> pages =
        List.of(new ExtractedPage(1, "contenido suficientemente largo del material"));
    stubFullIngestion(job, false);
    var seen = new java.util.concurrent.atomic.AtomicReference<AiCallAttribution>();
    when(embeddings.embedBatch(anyList(), any()))
        .thenAnswer(
            invocation -> {
              seen.set(AiCallScope.current());
              return List.of(new EmbeddingResult(new float[768], "m", "d"));
            });

    indexer.ingestText(job, pages);

    assertThat(seen.get().domain()).isEqualTo(AiCallDomain.RAG);
    assertThat(seen.get().courseCohortId()).isEqualTo(job.courseCohortId());
  }

  @Test
  void aPermanentEmbeddingFailurePropagatesInsteadOfLeavingChunksPending() {
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 1);
    List<ExtractedPage> pages =
        List.of(new ExtractedPage(1, "contenido suficientemente largo del material"));
    stubFullIngestion(job, false);
    when(embeddings.embedBatch(anyList(), any()))
        .thenThrow(new EmbeddingConfigurationException("La función embedding está deshabilitada"));

    assertThatThrownBy(() -> indexer.ingestText(job, pages))
        .isInstanceOf(EmbeddingConfigurationException.class);
  }

  @Test
  void aTransientEmbeddingFailureLeavesTheChunksPendingForReindex() {
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 1);
    List<ExtractedPage> pages =
        List.of(new ExtractedPage(1, "contenido suficientemente largo del material"));
    stubFullIngestion(job, false);
    when(embeddings.embedBatch(anyList(), any()))
        .thenThrow(new EmbeddingTimeoutException("el proveedor no responde"));

    RagDocument result = indexer.ingestText(job, pages).document();

    assertThat(result.chunkCount()).isEqualTo(1);
  }

  private void stubFullIngestion(RagIngestionJob job, boolean replacing) {
    when(documents.activeVersion(job.courseCohortId(), job.contentId())).thenReturn(Optional.empty());
    when(documents.findActiveByContent(job.courseCohortId(), job.contentId()))
        .thenReturn(
            replacing
                ? List.of(
                    new RagDocument(
                        new RagDocument.Identity(
                            UUID.randomUUID(), job.courseCohortId(), OffsetDateTime.now()),
                        new RagDocument.Metadata("m.pdf", 10, 1, 1, "preview"),
                        new RagDocument.Lifecycle(true)))
                : List.of());
    when(documents.findNotRetiredByCourseAndHash(any(), any())).thenReturn(Optional.empty());
    when(pageClassification.classify(anyList())).thenReturn(List.of());
    when(embeddings.embedBatch(anyList(), any()))
        .thenReturn(List.of(new EmbeddingResult(new float[768], "m", "d")));
    when(jobs.lockClaim(job)).thenReturn(true);
    when(documents.saveMaterial(any(), any(), any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
  }

  @Test
  void theIndexerDelegatesImageClassificationForImageMaterials() {
    RagIngestionJob job = imageJob();
    byte[] bytes = {(byte) 0x89, 'P', 'N', 'G'};
    stubFullIngestion(job, false);

    indexer.ingestText(job, List.of(new ExtractedPage(1, "texto reconocido de la imagen")), bytes);

    verify(visualIndexer).classifyImageChunks(any(), eq("image/png"), eq(bytes), anyList());
  }

  private RagIngestionJob imageJob() {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source(
            "cnt-img", SourceType.FILE, "http://example.com/f.png", null, 1, null,
            null, null, "image/png", "f.png", 4L, null, null, null, null, null, null, null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 1, null, null));
  }

  @Test
  void newVersionOfAnExistingMaterialEntersInactiveWithoutAutoReplacing() {
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 2);
    List<ExtractedPage> pages =
        List.of(new ExtractedPage(1, "contenido suficientemente largo del material nuevo"));
    stubFullIngestion(job, true);

    RagDocument result = indexer.ingestText(job, pages).document();

    assertThat(result.active()).isFalse();
    org.mockito.ArgumentCaptor<RagDocument> saved =
        org.mockito.ArgumentCaptor.forClass(RagDocument.class);
    verify(documents).saveMaterial(saved.capture(), any(), any());
    assertThat(saved.getValue().active())
        .as("la versión de reemplazo queda pasiva hasta la activación docente")
        .isFalse();
    verify(documents, never()).replaceActiveMaterial(any(), any(), any());
  }

  // Registro 2026-11-17: después de escribir los fragmentos, el índice léxico recibe el idioma que
  // declaró Cursos para el material.
  @Test
  void theDeclaredLanguageOfTheMaterialReachesTheIndex() {
    MaterialIndexPort materialIndex = mock(MaterialIndexPort.class);
    when(materialIndex.vectorsEnabled()).thenReturn(true);
    RagMaterialIndexer withIndex = new RagMaterialIndexer(
        new RagMaterialIndexer.Stores(materialIndex, documents, jobs,
            new RagMaterialIndexer.Writers(pageClassification, quality, null)),
        embeddings, new TextChunker(1000, 200, 1), visualIndexer, transactionManager, 8000L);
    RagIngestionJob job = new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source("cnt-1", SourceType.LINK, "http://example.com/material", null, 1,
            null, null, null, null, null, null, null, null, "en", null, null, null, null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 1, null, null));
    stubFullIngestion(job, false);

    RagDocument result = withIndex.ingestText(job,
        List.of(new ExtractedPage(1, "content of the material, long enough to be indexed"))).document();

    verify(materialIndex).setLexicalLanguage(result.id(), "en");
  }

  // Revisión del PR #515: el mismo contenido publicado con otro idioma reutiliza el documento,
  // que pasa al idioma de esta publicación.
  @Test
  void reusingTheSameContentAppliesTheLanguageOfThisPublication() {
    MaterialIndexPort materialIndex = mock(MaterialIndexPort.class);
    RagMaterialIndexer withIndex = new RagMaterialIndexer(
        new RagMaterialIndexer.Stores(materialIndex, documents, jobs,
            new RagMaterialIndexer.Writers(pageClassification, quality, null)),
        embeddings, new TextChunker(1000, 200, 1), visualIndexer, transactionManager, 8000L);
    RagIngestionJob job = new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source("cnt-1", SourceType.LINK, "http://example.com/material", null, 1,
            null, null, null, null, null, null, null, null, "en", null, null, null, null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 1, null, null));
    byte[] bytes = "%PDF-1.7 mismo contenido en inglés".getBytes(StandardCharsets.UTF_8);
    RagDocument alreadyIndexed = existing(job, 2);
    when(documents.activeVersion(job.courseCohortId(), job.contentId()))
        .thenReturn(Optional.empty());
    when(documents.findNotRetiredByCourseAndHash(job.courseCohortId(), sha256(bytes)))
        .thenReturn(Optional.of(alreadyIndexed));

    withIndex.ingestText(job, List.of(new ExtractedPage(1, "text")), bytes);

    verify(materialIndex).setLexicalLanguage(alreadyIndexed.id(), "en");
    verify(materialIndex, never()).indexChunks(any(), anyList(), any());
  }

  @Test
  void firstVersionOfAMaterialEntersActive() {
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 1);
    List<ExtractedPage> pages =
        List.of(new ExtractedPage(1, "contenido suficientemente largo del primer material"));
    stubFullIngestion(job, false);

    RagDocument result = indexer.ingestText(job, pages).document();

    assertThat(result.active()).isTrue();
    verify(documents).saveMaterial(any(), any(), any());
  }

  private RagIngestionJob fileJob(String mediaType, String fileName) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source(
            "cnt-1", SourceType.FILE, "https://storage/obj?sig=1", null, 1, null,
            "course-materials/cohorts/x/" + fileName, "a".repeat(64), mediaType, fileName, 10L,
            null, null, null, null, null, null, null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 1, null, null));
  }

  @Test
  void aNonPdfMaterialSkipsThePdfOnlyDiagramTableAndOcrSteps() {
    // Un .docx (contrato v1.3.0): PDFBox no lo abre, así que no se le buscan
    // diagramas, tablas ni páginas escaneadas.
    RagIngestionJob job =
        fileJob(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "resumen.docx");
    stubFullIngestion(job, false);
    byte[] docx = "PK\u0003\u0004word".getBytes(StandardCharsets.ISO_8859_1);

    indexer.ingestText(
        job, List.of(new ExtractedPage(1, "contenido suficientemente largo del resumen")), docx);

    verify(visualIndexer, never()).appendDiagramChunks(any(), any(), any(), any(), anyList());
    verify(visualIndexer, never()).appendTableChunks(any(), any(), any(), any(), anyList());
    verify(visualIndexer, never()).appendOcrChunks(any(), any(), anyList(), anyList());
  }

  @Test
  void aPdfMaterialStillRunsTheDiagramAndTableSteps() {
    RagIngestionJob job = fileJob("application/pdf", "apunte.pdf");
    stubFullIngestion(job, false);
    byte[] pdf = "%PDF-1.7 apunte".getBytes(StandardCharsets.ISO_8859_1);

    indexer.ingestText(
        job, List.of(new ExtractedPage(1, "contenido suficientemente largo del apunte")), pdf);

    verify(visualIndexer).appendDiagramChunks(any(), any(), any(), eq(pdf), anyList());
    verify(visualIndexer).appendTableChunks(any(), any(), any(), eq(pdf), anyList());
  }

  @Test
  void emptyMaterialWithoutBytesSkipsContentHashLookup() {
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 1);
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, ""));
    stubFullIngestion(job, false);

    assertThatThrownBy(() -> indexer.ingestText(job, pages))
        .isInstanceOf(
            ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException.class);

    verify(documents, never()).findNotRetiredByCourseAndHash(any(), any());
  }

  @Test
  void aMaterialThatProducesNoChunksIsRejectedAsAQualityFailureBeforeWriting() {
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 1);
    List<ExtractedPage> pages = List.of(new ExtractedPage(1, ""));
    stubFullIngestion(job, false);

    assertThatThrownBy(() -> indexer.ingestText(job, pages))
        .isInstanceOf(
            ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException.class)
        .hasMessageContaining("NO_INDEXABLE_CHUNKS");

    verify(documents, never()).saveMaterial(any(), any(), any());
    verify(embeddings, never()).embedBatch(anyList(), any());
  }

  /** Descriptor de referencia (FILE) con fileName visible y URL prefirmada. */
  private RagIngestionJob fileJobWithDescriptor(String url, String fileName) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source(
            "cnt-1", SourceType.FILE, url, null, 1, null, "course-materials/cohorts/x/f.pdf",
            "a".repeat(64), "application/pdf", fileName, 2048L, null, null, null, null, null, null, null, null),
        new RagIngestionJob.Progress(RagJobState.RUNNING, 1, null, null));
  }

  /** #3964/seguridad: el nombre visible sale del descriptor, nunca de la URL
   * prefirmada (secreto). */
  @Test
  void theDisplayNameComesFromTheDescriptorAndNeverFromThePresignedUrl() {
    RagIngestionJob job =
        fileJobWithDescriptor("https://storage.internal/f.pdf?sig=secreto", "apunte.pdf");
    stubFullIngestion(job, false);

    indexer.ingestText(job, List.of(new ExtractedPage(1, "contenido suficientemente largo")));

    org.mockito.ArgumentCaptor<RagDocument> saved =
        org.mockito.ArgumentCaptor.forClass(RagDocument.class);
    verify(documents).saveMaterial(saved.capture(), any(), any());
    assertThat(saved.getValue().fileName()).isEqualTo("apunte.pdf").doesNotContain("http");
  }

  private static String sha256(byte[] payload) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
    } catch (Exception exception) {
      throw new IllegalStateException(exception);
    }
  }

  private static final DuplicateKeyException ONE_ACTIVE_COLLISION =
      new DuplicateKeyException(
          "duplicate key value violates unique constraint \"rag_documents_one_active_version_idx\"");

  /** Julieta, PR #103: la v1 ganó la carrera mientras se vectorizaba la v2. */
  @Test
  void aCollisionWithAnOlderActiveVersionStoresThisOnePassiveWithoutReembedding() {
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 2);
    when(documents.activeVersion(job.courseCohortId(), job.contentId()))
        .thenReturn(Optional.empty(), Optional.of(1));
    when(jobs.lockClaim(job)).thenReturn(true);
    when(documents.saveMaterial(any(), any(), any())).thenThrow(ONE_ACTIVE_COLLISION).thenReturn(null);

    RagDocument result = indexer.ingestText(job, List.of(new ExtractedPage(1, "material v2")))
        .document();

    assertThat(result.active()).isFalse();
    assertThat(result.version()).isEqualTo(2);
    verify(documents, times(2)).saveMaterial(any(), any(), any());
    verify(embeddings, times(1)).embedBatch(anyList(), any());
  }

  /** La v2 ganó la carrera: la v1 no se guarda y se devuelve la activa. */
  @Test
  void aCollisionWithANewerActiveVersionReturnsItWithoutStoringThisOne() {
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 1);
    RagDocument winner = existing(job, 1);
    when(documents.activeVersion(job.courseCohortId(), job.contentId()))
        .thenReturn(Optional.empty(), Optional.of(2));
    when(documents.findActiveByContent(job.courseCohortId(), job.contentId()))
        .thenReturn(List.of(), List.of(winner));
    when(jobs.lockClaim(job)).thenReturn(true);
    when(documents.saveMaterial(any(), any(), any())).thenThrow(ONE_ACTIVE_COLLISION);

    RagDocument result = indexer.ingestText(job, List.of(new ExtractedPage(1, "material v1")))
        .document();

    assertThat(result).isSameAs(winner);
    verify(documents, times(1)).saveMaterial(any(), any(), any());
  }

  /** Otra clave duplicada no es una carrera de versiones: sigue al worker. */
  @Test
  void anotherDuplicateKeyIsNotTreatedAsAVersionRace() {
    RagIngestionJob job = job(SourceType.LINK, "http://example.com/material", 1);
    when(documents.activeVersion(job.courseCohortId(), job.contentId())).thenReturn(Optional.empty());
    when(jobs.lockClaim(job)).thenReturn(true);
    when(documents.saveMaterial(any(), any(), any()))
        .thenThrow(new DuplicateKeyException("duplicate key value violates \"rag_chunks_pkey\""));

    assertThatThrownBy(() -> indexer.ingestText(job, List.of(new ExtractedPage(1, "material"))))
        .isInstanceOf(DuplicateKeyException.class);
    verify(documents, times(1)).saveMaterial(any(), any(), any());
  }
}
