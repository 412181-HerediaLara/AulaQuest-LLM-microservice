package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentActivationException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Integración real (Postgres + Flyway) del repositorio JDBC de fuentes RAG (EP-09). */
class RagDocumentRepositoryIT extends AbstractIntegrationIT {
  @Autowired RagDocumentRepository repository;
  @Autowired PgVectorStoreAdapter vectorStore;
  @Autowired JdbcTemplate jdbc;

  private RagDocument document(UUID cohort, String fileName, boolean active) {
    // El trigger de organización copia el dueño solo si el curso ya está registrado al insertar.
    ownCourse(cohort);
    return new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
        new RagDocument.Metadata(fileName, 100, 3, 7, "preview"),
        new RagDocument.Lifecycle(active));
  }

  @Test
  void savesAndReadsBackAllTheDocumentFields() {
    UUID cohort = UUID.randomUUID();
    RagDocument document = document(cohort, "docker.pdf", true);

    repository.save(document, "pdf-bytes".getBytes());
    Optional<RagDocument> found = repository.findById(document.id());

    assertThat(found).isPresent();
    assertThat(found.get().courseCohortId()).isEqualTo(cohort);
    assertThat(found.get().fileName()).isEqualTo("docker.pdf");
    assertThat(found.get().fileSizeBytes()).isEqualTo(100);
    assertThat(found.get().pageCount()).isEqualTo(3);
    assertThat(found.get().chunkCount()).isEqualTo(7);
    assertThat(found.get().previewText()).isEqualTo("preview");
    assertThat(found.get().active()).isTrue();
  }

  @Test
  @Tag(RagRegressionIT.TAG)
  void findActiveByCourseReturnsOnlyTheActiveDocumentsOfThatCohort() {
    UUID cohort = UUID.randomUUID();
    RagDocument active = document(cohort, "active.pdf", true);
    RagDocument inactive = document(cohort, "inactive.pdf", false);
    repository.save(active, "pdf".getBytes());
    repository.save(inactive, "pdf".getBytes());

    var result = repository.findActiveByCourse(cohort);

    assertThat(result).extracting(RagDocument::id).containsExactly(active.id());
  }

  @Test
  @Tag(RagRegressionIT.TAG)
  void findActiveByCourseNeverLeaksDocumentsFromAnotherCohort() {
    UUID cohortA = UUID.randomUUID();
    UUID cohortB = UUID.randomUUID();
    RagDocument docA = document(cohortA, "a.pdf", true);
    RagDocument docB = document(cohortB, "b.pdf", true);
    repository.save(docA, "pdf".getBytes());
    repository.save(docB, "pdf".getBytes());

    assertThat(repository.findActiveByCourse(cohortA))
        .extracting(RagDocument::fileName)
        .containsExactly("a.pdf");
    assertThat(repository.findActiveByCourse(cohortB))
        .extracting(RagDocument::fileName)
        .containsExactly("b.pdf");
  }

  @Test
  void deactivateIsLogicalAndKeepsTheAuditRow() {
    UUID cohort = UUID.randomUUID();
    RagDocument document = document(cohort, "doc.pdf", true);
    repository.save(document, "pdf".getBytes());

    repository.deactivate(document.id());

    assertThat(repository.findActiveByCourse(cohort)).isEmpty();
    Optional<RagDocument> stillThere = repository.findById(document.id());
    assertThat(stillThere).isPresent();
    assertThat(stillThere.get().active()).isFalse();
  }

  @Test
  void getPdfBytesReturnsTheExactBytesThatWereStored() {
    UUID id = UUID.randomUUID();
    UUID cohort = UUID.randomUUID();
    ownCourse(cohort);
    byte[] original = "contenido-binario-del-pdf".getBytes();
    repository.save(
        new RagDocument(
            new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("doc.pdf", original.length, 1, 1, "preview"),
            new RagDocument.Lifecycle(true)),
        original);

    assertThat(repository.getPdfBytes(id)).isEqualTo(original);
  }

  @Test
  void getPdfBytesIsNullForAnUnknownDocument() {
    assertThat(repository.getPdfBytes(UUID.randomUUID())).isNull();
  }

  @Test
  void findByIdIsEmptyForAnUnknownDocument() {
    assertThat(repository.findById(UUID.randomUUID())).isEmpty();
  }

  /** Tarea #4605 (CA2): la re-ingesta idéntica se detecta por cohorte + content_id + hash. */  @Test
  void findByContentAndHashFindsTheVersionWithThatExactContent() {
    UUID cohort = UUID.randomUUID();
    RagDocument doc = document(cohort, "material.pdf", true);
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            "cnt-1", SourceType.FILE, "http://example.com/f.pdf", null, 1, null);
    repository.saveMaterial(doc, source, "hash-v1");

    assertThat(repository.findByContentAndHash(cohort, "cnt-1", "hash-v1"))
        .map(RagDocument::id)
        .contains(doc.id());
    assertThat(repository.findByContentAndHash(cohort, "cnt-1", "otro-hash")).isEmpty();
    assertThat(repository.findByContentAndHash(UUID.randomUUID(), "cnt-1", "hash-v1")).isEmpty();
  }

  /** C1 (PR #96): una versión retirada no puede reutilizarse como "ya indexada".
   * Como {@code activate} rechaza reactivar un material retirado, reutilizarlo
   * dejaría el contenido sin forma de volver a entrar. */
  @Test
  void findByContentAndHashIgnoresRetiredVersions() {
    UUID cohort = UUID.randomUUID();
    RagDocument doc = document(cohort, "retirado.pdf", true);
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            "cnt-r", SourceType.FILE, "http://example.com/r.pdf", null, 1, null);
    repository.saveMaterial(doc, source, "hash-retirado");
    repository.retire(doc.id());

    assertThat(repository.findByContentAndHash(cohort, "cnt-r", "hash-retirado")).isEmpty();
  }

  /** Dedup de contenido (Fase 2): la huella se busca por cohorte, sin content_id. */
  @Test
  void findNotRetiredByCourseAndHashIgnoresTheContentId() {
    UUID cohort = UUID.randomUUID();
    RagDocument doc = document(cohort, "dedup.pdf", true);
    repository.saveMaterial(doc, source("cnt-1"), "hash-dedup");

    assertThat(repository.findNotRetiredByCourseAndHash(cohort, "hash-dedup"))
        .map(RagDocument::id)
        .contains(doc.id());
    assertThat(repository.findNotRetiredByCourseAndHash(cohort, "otro-hash")).isEmpty();
    assertThat(repository.findNotRetiredByCourseAndHash(UUID.randomUUID(), "hash-dedup")).isEmpty();
  }

  /** El índice de V157 impide dos documentos activos con la misma huella en la cohorte. */
  @Test
  void ownedVersionDoesNotUseAnotherMaterialsSharedDocument() {
    UUID cohort = UUID.randomUUID();
    RagDocument shared = document(cohort, "shared.pdf", true);
    repository.saveMaterial(shared, source("owner"), "hash-owned-version");
    repository.linkMaterial(cohort, "borrower", shared.id(), true);

    assertThat(repository.activeVersion(cohort, "borrower")).isPresent();
    assertThat(repository.ownedActiveVersion(cohort, "borrower")).isEmpty();
    assertThat(repository.ownedActiveVersion(cohort, "owner")).isPresent();
  }

  @Test
  void aSecondActiveDocumentWithTheSameHashIsRejected() {
    UUID cohort = UUID.randomUUID();
    repository.saveMaterial(document(cohort, "a.pdf", true), source("cnt-a"), "hash-dup");

    assertThatThrownBy(
            () ->
                repository.saveMaterial(
                    document(cohort, "b.pdf", true), source("cnt-b"), "hash-dup"))
        .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
  }

  /** Enlaces material→documento para el retiro correcto (Fase 2). */
  @Test
  void linksMaterialsToTheSameDocumentAndCountsThem() {
    UUID cohort = UUID.randomUUID();
    RagDocument doc = document(cohort, "shared.pdf", true);
    repository.saveMaterial(doc, source("cnt-1"), "hash-shared");
    repository.linkMaterial(cohort, "cnt-1", doc.id(), true);
    repository.linkMaterial(cohort, "cnt-2", doc.id(), true);

    assertThat(repository.findLinkedToContent(cohort, "cnt-2"))
        .extracting(RagDocument::id)
        .containsExactly(doc.id());
    assertThat(repository.activeLinks(doc.id())).isEqualTo(2L);

    repository.removeLinksForContent(cohort, "cnt-2");
    assertThat(repository.activeLinks(doc.id())).isEqualTo(1L);
    repository.removeLinksForCourse(cohort);
    assertThat(repository.activeLinks(doc.id())).isZero();
  }

  /** La unidad es del material: un documento compartido conserva la unidad de
   * cada enlace y no pisa la del canónico con la última subida. */
  @Test
  void sharedLinksKeepTheirOwnUnitAndTopicWithoutOverwritingTheCanonicalDocument() {
    UUID cohort = UUID.randomUUID();
    RagDocument shared = document(cohort, "shared.pdf", true);
    repository.saveMaterial(shared, source("cnt-a"), "hash-shared");

    repository.linkMaterial(
        cohort, "cnt-a", shared.id(), true,
        new RagMaterialDocumentPort.MaterialMetadata("a.pdf", "Unidad I", "Pradera"));
    repository.linkMaterial(
        cohort, "cnt-b", shared.id(), true,
        new RagMaterialDocumentPort.MaterialMetadata("b.pdf", "Unidad II", "Piratas"));

    assertThat(linkMetadata(cohort, "cnt-a", shared.id()))
        .containsExactly("a.pdf", "Unidad I", "Pradera");
    assertThat(linkMetadata(cohort, "cnt-b", shared.id()))
        .containsExactly("b.pdf", "Unidad II", "Piratas");
    // Compartido: el canónico mantiene la metadata del primer enlace.
    assertThat(documentMetadata(shared.id()))
        .containsExactly("a.pdf", "Unidad I", "Pradera");
  }

  /** Con un único material, el canónico se sincroniza para consumidores legacy. */
  @Test
  void theCanonicalDocumentFollowsTheSoleMaterialMetadata() {
    UUID cohort = UUID.randomUUID();
    RagDocument doc = document(cohort, "old.pdf", true);
    repository.saveMaterial(doc, source("cnt-a"), "hash-sole");

    repository.linkMaterial(
        cohort, "cnt-a", doc.id(), true,
        new RagMaterialDocumentPort.MaterialMetadata("nueva.pdf", "Unidad III", "Robots"));

    assertThat(documentMetadata(doc.id()))
        .containsExactly("nueva.pdf", "Unidad III", "Robots");
  }

  private List<String> linkMetadata(UUID cohort, String contentId, UUID documentId) {
    Map<String, Object> row =
        jdbc.queryForMap(
            "select file_name, unit, topic from llm.rag_material_documents"
                + " where course_cohort_id = ? and content_id = ? and document_id = ?",
            cohort,
            contentId,
            documentId);
    return List.of(
        String.valueOf(row.get("file_name")),
        String.valueOf(row.get("unit")),
        String.valueOf(row.get("topic")));
  }

  private List<String> documentMetadata(UUID documentId) {
    Map<String, Object> row =
        jdbc.queryForMap(
            "select file_name, unit, topic from llm.rag_documents where id = ?", documentId);
    return List.of(
        String.valueOf(row.get("file_name")),
        String.valueOf(row.get("unit")),
        String.valueOf(row.get("topic")));
  }

  /** B2(a): el switch de versión del dueño no desactiva un doc compartido. */
  @Test
  void theOwnerSwitchKeepsASharedDocumentServed() {
    UUID cohort = UUID.randomUUID();
    RagDocument shared = document(cohort, "shared.pdf", true);
    RagDocument newVersion = document(cohort, "shared-v2.pdf", false);
    repository.saveMaterial(shared, source("cnt-a"), "hash-shared");
    repository.saveMaterial(newVersion, source("cnt-a"), "hash-v2");
    repository.linkMaterial(cohort, "cnt-a", shared.id(), true);
    repository.linkMaterial(cohort, "cnt-b", shared.id(), true);

    repository.switchActiveDocument(cohort, "cnt-a", newVersion.id());

    assertThat(repository.findById(shared.id()).orElseThrow().active()).isTrue();
    assertThat(repository.findById(newVersion.id()).orElseThrow().active()).isTrue();
    assertThat(repository.findActiveByContent(cohort, "cnt-a"))
        .extracting(RagDocument::id)
        .containsExactly(newVersion.id());
    assertThat(repository.findActiveByContent(cohort, "cnt-b"))
        .extracting(RagDocument::id)
        .contains(shared.id());
  }

  /** Retirar el dueño de un doc compartido no lo deja "activo" para el material retirado. */
  @Test
  void retiringTheOwnerReleasesASharedDocumentFromItsContentId() {
    UUID cohort = UUID.randomUUID();
    RagDocument shared = document(cohort, "shared.pdf", true);
    repository.saveMaterial(shared, source("cnt-a"), "hash-shared-owner");
    repository.linkMaterial(cohort, "cnt-a", shared.id(), true);
    repository.linkMaterial(cohort, "cnt-b", shared.id(), true);

    repository.removeLinksForContent(cohort, "cnt-a");

    assertThat(repository.findActiveByContent(cohort, "cnt-a")).isEmpty();
    assertThat(repository.activeVersion(cohort, "cnt-a")).isEmpty();
    assertThat(repository.findActiveByContent(cohort, "cnt-b"))
        .extracting(RagDocument::id)
        .containsExactly(shared.id());
  }

  /** Los candados de contenido se toman siempre en el mismo orden. */
  @Test
  void contentHashesAreListedInAStableOrder() {
    UUID cohort = UUID.randomUUID();
    repository.saveMaterial(document(cohort, "z.pdf", false), source("cnt-a"), "hash-z");
    repository.saveMaterial(document(cohort, "a.pdf", false), source("cnt-a"), "hash-a");

    assertThat(repository.contentHashesForContent(cohort, "cnt-a"))
        .containsExactly("hash-a", "hash-z");
  }

  /** B2(b): dedup sobre un doc ajeno conmuta la versión del material. */
  @Test
  void dedupingOntoACanonicalSwitchesTheMaterialsVersion() {
    UUID cohort = UUID.randomUUID();
    RagDocument own = document(cohort, "a-v1.pdf", true);
    RagDocument canonical = document(cohort, "b.pdf", true);
    repository.saveMaterial(own, source("cnt-a"), "hash-a1");
    repository.saveMaterial(canonical, source("cnt-b"), "hash-b");
    repository.linkMaterial(cohort, "cnt-a", own.id(), true);
    repository.linkMaterial(cohort, "cnt-b", canonical.id(), true);

    repository.switchActiveDocument(cohort, "cnt-a", canonical.id());

    assertThat(repository.findById(own.id()).orElseThrow().active()).isFalse();
    assertThat(repository.findActiveByContent(cohort, "cnt-a"))
        .extracting(RagDocument::id)
        .containsExactly(canonical.id());
  }

  private static RagIngestionJob.Source source(String contentId) {
    return new RagIngestionJob.Source(
        contentId, SourceType.FILE, "http://example.com/f.pdf", null, 1, null);
  }

  /** #3964/T16: el material por referencia no guarda la URL prefirmada (secreto) como origen. */
  @Test
  void saveMaterialStoresTheObjectReferenceInsteadOfThePresignedUrl() {
    UUID cohort = UUID.randomUUID();
    RagDocument doc = document(cohort, "material.pdf", true);
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            "cnt-ref",
            SourceType.FILE,
            "https://storage.internal/f.pdf?sig=secreto",
            null,
            1,
            null,
            "course-materials/cohorts/x/f.pdf",
            "a".repeat(64),
            "application/pdf",
            "f.pdf",
            2048L,
            null,
            null,
            null, null, null, null, null, null);
    repository.saveMaterial(doc, source, "a".repeat(64));

    Map<String, Object> row =
        jdbc.queryForMap(
            "select source_url, object_ref from llm.rag_documents where id = ?", doc.id());
    assertThat(row.get("source_url")).isEqualTo("course-materials/cohorts/x/f.pdf");
    assertThat(row.get("source_url")).isNotEqualTo(source.url());
    assertThat(row.get("object_ref")).isEqualTo("course-materials/cohorts/x/f.pdf");
  }

  /** T33: los chunks no duplican metadata pedagógica; la consultan por JOIN con su documento. */
  @Test
  void materialUnitAndTopicAreAvailableFromChunksThroughTheDocumentJoin() {
    UUID cohort = UUID.randomUUID();
    RagDocument document = document(cohort, "vectores.pdf", true);
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            "cnt-unit-topic",
            SourceType.FILE,
            "https://storage.internal/vectores.pdf?sig=secreto",
            null,
            1,
            null,
            "course-materials/cohorts/x/vectores.pdf",
            "a".repeat(64),
            "application/pdf",
            "vectores.pdf",
            2048L,
            "Unidad 1",
            "Vectores",
            "es", null, null, null, null, null);
    repository.saveMaterial(document, source, "a".repeat(64));
    vectorStore.indexChunks(
        document.id(),
        List.of(
            DocumentChunk.nuevo(
                cohort, document.id(), document.fileName(), 1, 0, "Un vector tiene magnitud.")),
        null);

    Map<String, Object> metadata =
        jdbc.queryForMap(
            "select d.unit, d.topic from llm.rag_chunks c join llm.rag_documents d"
                + " on d.id = c.document_id where c.document_id = ?",
            document.id());

    assertThat(metadata).containsEntry("unit", "Unidad 1").containsEntry("topic", "Vectores");
  }

  @Test
  void legacyMaterialKeepsNullUnitAndTopic() {
    UUID cohort = UUID.randomUUID();
    RagDocument document = document(cohort, "legacy.pdf", true);
    RagIngestionJob.Source source =
        new RagIngestionJob.Source(
            "cnt-legacy", SourceType.FILE, "https://storage.internal/legacy.pdf", null, 1, null);
    repository.saveMaterial(document, source, null);

    Map<String, Object> metadata =
        jdbc.queryForMap("select unit, topic from llm.rag_documents where id = ?", document.id());
    assertThat(metadata).containsEntry("unit", null).containsEntry("topic", null);
  }

  /** El retiro lógico conserva los chunks para auditoría (no hay DELETE en cascada): solo dejan de
   * participar de la búsqueda porque {@code searchTopK} filtra {@code active} en el join. */
  @Test
  void deactivateKeepsTheChunksOfTheDocument() {
    UUID cohort = UUID.randomUUID();
    RagDocument document = document(cohort, "doc.pdf", true);
    repository.save(document, "pdf".getBytes());
    vectorStore.indexChunks(
        document.id(),
        List.of(
            DocumentChunk.nuevo(document.courseCohortId(), document.id(), "doc.pdf", 1, 0, "uno"),
            DocumentChunk.nuevo(document.courseCohortId(), document.id(), "doc.pdf", 2, 1, "dos")),
        null);

    repository.deactivate(document.id());

    assertThat(vectorStore.getChunks(document.id()))
        .extracting(DocumentChunk::contentText)
        .containsExactly("uno", "dos");
  }

  @Test
  void activateTurnsAPendingVersionActive() {
    UUID cohort = UUID.randomUUID();
    RagDocument document = document(cohort, "doc.pdf", false);
    repository.save(document, "pdf".getBytes());

    repository.activate(cohort, document.id());

    assertThat(repository.findById(document.id()).orElseThrow().active()).isTrue();
  }

  @Test
  void activateRejectsAnUnknownDocument() {
    assertThatThrownBy(() -> repository.activate(UUID.randomUUID(), UUID.randomUUID()))
        .isInstanceOf(RagDocumentNotFoundException.class);
  }

  @Test
  void activateRejectsARetiredDocument() {
    UUID cohort = UUID.randomUUID();
    RagDocument document = document(cohort, "doc.pdf", true);
    repository.save(document, "pdf".getBytes());
    repository.retire(document.id());

    assertThatThrownBy(() -> repository.activate(cohort, document.id()))
        .isInstanceOf(RagDocumentActivationException.class);
  }

  @Test
  void activateRejectsADocumentWithoutChunks() {
    UUID cohort = UUID.randomUUID();
    RagDocument empty =
        new RagDocument(
            new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("empty.pdf", 10, 1, 0, "preview"),
            new RagDocument.Lifecycle(false));
    repository.save(empty, "pdf".getBytes());

    assertThatThrownBy(() -> repository.activate(cohort, empty.id()))
        .isInstanceOf(RagDocumentActivationException.class);
  }
}
