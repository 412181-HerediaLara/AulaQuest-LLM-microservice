package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagQualityReportRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Integración real (Postgres + Flyway) del reporte de calidad de ingesta (HU #3989). */
class RagQualityReportRepositoryIT extends AbstractIntegrationIT {

  @Autowired RagQualityReportRepository reports;
  @Autowired RagDocumentRepository documents;

  private UUID seedDocument(UUID cohort, String contentId) {
    UUID id = UUID.randomUUID();
    documents.save(
        new RagDocument(
            new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
            new RagDocument.Metadata("doc.pdf", 100, 1, 1, "p"),
            new RagDocument.Lifecycle(true)),
        "pdf".getBytes());
    return id;
  }

  @Test
  void savesAndReadsBackTheLatestReport() {
    UUID cohort = UUID.randomUUID();
    UUID documentId = seedDocument(cohort, "c-1");

    reports.save(
        new QualityReport(documentId, cohort, "c-1", 1, 2, 500.0, 0.01, 0, 100, true, null));

    Optional<QualityReport> found = reports.findLatestByDocument(documentId);
    assertThat(found).isPresent();
    assertThat(found.get().passed()).isTrue();
    assertThat(found.get().charsPerPageAvg()).isEqualTo(500.0);
    assertThat(found.get().contentId()).isEqualTo("c-1");
  }

  @Test
  void findLatestIsEmptyForAnUnknownDocument() {
    assertThat(reports.findLatestByDocument(UUID.randomUUID())).isEmpty();
  }
}
