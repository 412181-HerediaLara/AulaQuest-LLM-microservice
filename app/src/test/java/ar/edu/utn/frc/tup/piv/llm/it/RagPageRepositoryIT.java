package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagPageRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractionRoute;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagPage;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Integración real (Postgres + Flyway) del repositorio de páginas clasificadas (HU #3989). */
class RagPageRepositoryIT extends AbstractIntegrationIT {

  @Autowired RagPageRepository pages;
  @Autowired RagDocumentRepository documents;

  private UUID seedDocument(UUID cohort, String contentId) {
    UUID id = UUID.randomUUID();
    documents.save(
        new RagDocument(
            new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("doc.pdf", 100, 2, 2, "preview"),
            new RagDocument.Lifecycle(true)),
        "pdf".getBytes());
    return id;
  }

  @Test
  void persistsAndReadsBackTheClassifiedPagesInOrder() {
    UUID cohort = UUID.randomUUID();
    UUID documentId = seedDocument(cohort, "c-1");

    pages.replaceAll(
        documentId,
        List.of(
            new RagPage(1, PageType.TEXT, ExtractionRoute.TEXT, 1200, 0.0),
            new RagPage(2, PageType.SCANNED_TEXT, ExtractionRoute.OCR, 0, 0.9)));

    List<RagPage> found = pages.findByDocument(documentId);
    assertThat(found).extracting(RagPage::pageNumber).containsExactly(1, 2);
    assertThat(found.get(0).pageType()).isEqualTo(PageType.TEXT);
    assertThat(found.get(1).pageType()).isEqualTo(PageType.SCANNED_TEXT);
    assertThat(found.get(1).extractionRoute()).isEqualTo(ExtractionRoute.OCR);
    assertThat(found.get(1).imageAreaRatio()).isEqualTo(0.9);
  }

  @Test
  void replaceAllOverwritesThePreviousClassification() {
    UUID documentId = seedDocument(UUID.randomUUID(), "c-2");
    pages.replaceAll(
        documentId, List.of(new RagPage(1, PageType.TEXT, ExtractionRoute.TEXT, 10, 0.0)));

    pages.replaceAll(
        documentId, List.of(new RagPage(1, PageType.TABLE, ExtractionRoute.TABLE_EXTRACTION, 10, 0.0)));

    List<RagPage> found = pages.findByDocument(documentId);
    assertThat(found).hasSize(1);
    assertThat(found.get(0).pageType()).isEqualTo(PageType.TABLE);
  }

  @Test
  void noopRepositoryDoesNotTouchTheDatabase() {
    UUID cohort = UUID.randomUUID();
    UUID documentId = seedDocument(cohort, "c-3");

    RagPageRepository.noop().replaceAll(
        documentId, List.of(new RagPage(1, PageType.TEXT, ExtractionRoute.TEXT, 10, 0.0)));

    assertThat(pages.findByDocument(documentId)).isEmpty();
    assertThat(RagPageRepository.noop().findByDocument(documentId)).isEmpty();
  }
}
