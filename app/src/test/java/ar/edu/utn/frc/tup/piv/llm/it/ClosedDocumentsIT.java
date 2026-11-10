package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MaterialSectionRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Integración real (Postgres + Flyway) de los documentos que quedan fuera de las
 * secciones disponibles: solo lo que una sección conocida y cerrada deja afuera. */
class ClosedDocumentsIT extends AbstractIntegrationIT {
  @Autowired MaterialSectionRepository sections;
  @Autowired RagDocumentRepository documents;
  @Autowired JdbcTemplate jdbc;

  private UUID save(UUID cohort, String name) {
    UUID id = UUID.randomUUID();
    documents.save(new RagDocument(
        new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata(name + ".pdf", 100, 1, 1, "preview"),
        new RagDocument.Lifecycle(true)), "pdf".getBytes());
    return id;
  }

  private UUID linked(UUID cohort, String contentId, boolean active) {
    UUID id = save(cohort, contentId);
    link(cohort, contentId, id, active);
    return id;
  }

  private void link(UUID cohort, String contentId, UUID document, boolean active) {
    documents.linkMaterial(cohort, contentId, document, active,
        new RagMaterialDocumentPort.MaterialMetadata(contentId + ".pdf", null, null));
  }

  private UUID unlinked(UUID cohort, String contentId) {
    UUID id = save(cohort, contentId);
    jdbc.update("update llm.rag_documents set content_id = ? where id = ?", contentId, id);
    return id;
  }

  @Test
  void onlyDocumentsOfKnownSectionsOutsideTheAvailableOnesAreClosed() {
    UUID cohort = UUID.randomUUID();
    UUID open = UUID.randomUUID();
    UUID closed = UUID.randomUUID();

    UUID inOpen = linked(cohort, "in-open", true);
    UUID inClosed = linked(cohort, "in-closed", true);
    UUID noSection = linked(cohort, "no-section", true);
    UUID noRow = linked(cohort, "no-row", true);
    UUID direct = save(cohort, "direct");
    UUID unlinkedClosed = unlinked(cohort, "unlinked-closed");
    UUID unlinkedOpen = unlinked(cohort, "unlinked-open");
    UUID unlinkedUnknown = unlinked(cohort, "unlinked-unknown");
    UUID sharedMixed = save(cohort, "shared-mixed");
    link(cohort, "shared-in-closed", sharedMixed, true);
    link(cohort, "shared-in-open", sharedMixed, true);
    UUID sharedClosed = save(cohort, "shared-closed");
    link(cohort, "shared-closed-a", sharedClosed, true);
    link(cohort, "shared-closed-b", sharedClosed, true);
    UUID inactiveLink = linked(cohort, "inactive-link", false);

    sections.put(cohort, "in-open", open);
    sections.put(cohort, "in-closed", closed);
    sections.put(cohort, "no-section", null);
    sections.put(cohort, "unlinked-closed", closed);
    sections.put(cohort, "unlinked-open", open);
    sections.put(cohort, "shared-in-closed", closed);
    sections.put(cohort, "shared-in-open", open);
    sections.put(cohort, "shared-closed-a", closed);
    sections.put(cohort, "shared-closed-b", closed);
    sections.put(cohort, "inactive-link", closed);

    Set<UUID> result = sections.closedDocuments(cohort, Set.of(open));

    assertThat(result).containsExactlyInAnyOrder(inClosed, unlinkedClosed, sharedClosed);
    assertThat(result).doesNotContain(inOpen, noSection, noRow, direct, unlinkedOpen, unlinkedUnknown,
        sharedMixed, inactiveLink);
  }

  @Test
  void withoutAnyAvailableSectionEveryDocumentOfAKnownSectionIsClosed() {
    UUID cohort = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    UUID inSection = linked(cohort, "in-section", true);
    UUID noSection = linked(cohort, "no-section", true);
    sections.put(cohort, "in-section", section);

    assertThat(sections.closedDocuments(cohort, Set.of())).containsExactly(inSection);
    assertThat(sections.closedDocuments(cohort, Set.of())).doesNotContain(noSection);
  }

  @Test
  void aSectionBecomingAvailableAgainReopensItsDocumentsWithoutReindexing() {
    UUID cohort = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    UUID doc = linked(cohort, "window", true);
    sections.put(cohort, "window", section);

    assertThat(sections.closedDocuments(cohort, Set.of())).containsExactly(doc);
    assertThat(sections.closedDocuments(cohort, Set.of(section))).isEmpty();
  }

  @Test
  void documentsOfAnotherCohortAreNeverReported() {
    UUID cohort = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    linked(other, "foreign", true);
    sections.put(other, "foreign", section);

    assertThat(sections.closedDocuments(cohort, Set.of())).isEmpty();
  }
}
