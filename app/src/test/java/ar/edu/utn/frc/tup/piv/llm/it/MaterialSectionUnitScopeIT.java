package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MaterialSectionRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Integración real (Postgres + Flyway) de la unidad y el orden de unidad de cada
 * material en {@code llm.rag_material_sections} (V191, HU 11990). */
class MaterialSectionUnitScopeIT extends AbstractIntegrationIT {
  @Autowired MaterialSectionRepository sections;
  @Autowired RagDocumentRepository documents;
  @Autowired JdbcTemplate jdbc;

  private void material(UUID cohort, String contentId, boolean active) {
    RagDocument document = new RagDocument(
        new RagDocument.Identity(UUID.randomUUID(), cohort, OffsetDateTime.now()),
        new RagDocument.Metadata(contentId + ".pdf", 100, 1, 1, "preview"),
        new RagDocument.Lifecycle(true));
    documents.save(document, "pdf".getBytes());
    documents.linkMaterial(cohort, contentId, document.id(), active,
        new RagMaterialDocumentPort.MaterialMetadata(contentId + ".pdf", null, null));
  }

  @Test
  void resolvesTheUnitOrderByTheMaterialSection() {
    UUID cohort = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    material(cohort, "cnt-1", true);
    sections.putPlacement(cohort, "cnt-1", new MaterialPlacement(section, null, 2));

    assertThat(sections.findUnitOrder(cohort, section)).hasValue(2);
  }

  @Test
  void resolvesTheUnitOrderByTheUnitSectionForSubUnitMaterial() {
    UUID cohort = UUID.randomUUID();
    UUID unit = UUID.randomUUID();
    material(cohort, "cnt-sub", true);
    sections.putPlacement(cohort, "cnt-sub", new MaterialPlacement(UUID.randomUUID(), unit, 3));

    assertThat(sections.findUnitOrder(cohort, unit)).hasValue(3);
  }

  @Test
  void picksTheHighestOrderWhenTheSectionHasSeveralMaterials() {
    UUID cohort = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    material(cohort, "cnt-1", true);
    material(cohort, "cnt-2", true);
    sections.putPlacement(cohort, "cnt-1", new MaterialPlacement(section, null, 2));
    sections.putPlacement(cohort, "cnt-2", new MaterialPlacement(section, null, 4));

    assertThat(sections.findUnitOrder(cohort, section)).hasValue(4);
  }

  @Test
  void isEmptyForAnUnknownSectionAnotherCohortOrNullArguments() {
    UUID cohort = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    material(cohort, "cnt-1", true);
    sections.putPlacement(cohort, "cnt-1", new MaterialPlacement(section, null, 2));

    assertThat(sections.findUnitOrder(cohort, UUID.randomUUID())).isEmpty();
    assertThat(sections.findUnitOrder(UUID.randomUUID(), section)).isEmpty();
    assertThat(sections.findUnitOrder(null, section)).isEmpty();
    assertThat(sections.findUnitOrder(cohort, null)).isEmpty();
  }

  @Test
  void ignoresMaterialWithoutAnActiveLink() {
    UUID cohort = UUID.randomUUID();
    UUID inactive = UUID.randomUUID();
    UUID retired = UUID.randomUUID();
    material(cohort, "cnt-inactive", false);
    sections.putPlacement(cohort, "cnt-inactive", new MaterialPlacement(inactive, null, 5));
    material(cohort, "cnt-retired", true);
    sections.putPlacement(cohort, "cnt-retired", new MaterialPlacement(retired, null, 1));
    documents.removeLinksForContent(cohort, "cnt-retired");

    assertThat(sections.findUnitOrder(cohort, inactive)).isEmpty();
    assertThat(sections.findUnitOrder(cohort, retired)).isEmpty();
  }

  @Test
  void aSectionBackfillKeepsTheUnitAndAPlacementReplacesItWhole() {
    UUID cohort = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    UUID moved = UUID.randomUUID();
    UUID unit = UUID.randomUUID();
    material(cohort, "cnt-1", true);
    sections.putPlacement(cohort, "cnt-1", new MaterialPlacement(section, unit, 2));

    sections.put(cohort, "cnt-1", moved);
    assertThat(row(cohort, "cnt-1"))
        .containsEntry("course_section_id", moved)
        .containsEntry("unit_section_id", unit)
        .containsEntry("unit_order", 2);

    sections.putPlacement(cohort, "cnt-1", new MaterialPlacement(section, null, 4));
    assertThat(row(cohort, "cnt-1"))
        .containsEntry("course_section_id", section)
        .containsEntry("unit_section_id", null)
        .containsEntry("unit_order", 4);
  }

  @Test
  void movingAMaterialToTheCohortRootClearsItsUnit() {
    UUID cohort = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    material(cohort, "cnt-1", true);
    sections.putPlacement(cohort, "cnt-1", new MaterialPlacement(section, UUID.randomUUID(), 3));

    sections.putPlacement(cohort, "cnt-1", new MaterialPlacement(null, null, null));

    assertThat(row(cohort, "cnt-1"))
        .containsEntry("course_section_id", null)
        .containsEntry("unit_section_id", null)
        .containsEntry("unit_order", null);
    assertThat(sections.findUnitOrder(cohort, section)).isEmpty();
  }

  private Map<String, Object> row(UUID cohort, String contentId) {
    return jdbc.queryForMap(
        "select course_section_id, unit_section_id, unit_order from llm.rag_material_sections"
            + " where course_cohort_id = ? and content_id = ?",
        cohort, contentId);
  }
  @Test
  void unitScopeDocumentsIncludesAllowedSectionsUnplacedAndDirectMaterials() {
    UUID cohort = UUID.randomUUID();
    UUID currentUnitSection = UUID.randomUUID();
    UUID subsequentUnitSection = UUID.randomUUID();

    // 1. Material in current unit -> included
    UUID docInUnit = createMaterialDoc(cohort, "cnt-in-unit", true);
    sections.putPlacement(cohort, "cnt-in-unit", new MaterialPlacement(currentUnitSection, null, 1));

    // 2. Material in subsequent unit -> excluded
    UUID docSubsequent = createMaterialDoc(cohort, "cnt-subsequent", true);
    sections.putPlacement(cohort, "cnt-subsequent", new MaterialPlacement(subsequentUnitSection, null, 2));

    // 3. Material without section (course_section_id IS NULL) -> included
    UUID docNoSection = createMaterialDoc(cohort, "cnt-no-sec", true);
    sections.putPlacement(cohort, "cnt-no-sec", new MaterialPlacement(null, null, null));

    // 4. Material without row in rag_material_sections -> included
    UUID docNoRow = createMaterialDoc(cohort, "cnt-no-row", true);

    // 5. Directly uploaded document (no links) -> included
    UUID docDirect = UUID.randomUUID();
    documents.save(new RagDocument(
        new RagDocument.Identity(docDirect, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("direct.pdf", 50, 1, 1, "preview"),
        new RagDocument.Lifecycle(true)), "direct".getBytes());

    // 6. Shared material link: doc has 2 links (one in subsequent unit, one in current unit) -> included
    UUID docShared = UUID.randomUUID();
    documents.save(new RagDocument(
        new RagDocument.Identity(docShared, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata("shared.pdf", 50, 1, 1, "preview"),
        new RagDocument.Lifecycle(true)), "shared".getBytes());
    documents.linkMaterial(cohort, "cnt-shared-subsequent", docShared, true,
        new RagMaterialDocumentPort.MaterialMetadata("shared.pdf", null, null));
    documents.linkMaterial(cohort, "cnt-shared-current", docShared, true,
        new RagMaterialDocumentPort.MaterialMetadata("shared.pdf", null, null));
    sections.putPlacement(cohort, "cnt-shared-subsequent", new MaterialPlacement(subsequentUnitSection, null, 2));
    sections.putPlacement(cohort, "cnt-shared-current", new MaterialPlacement(currentUnitSection, null, 1));

    // 7. Inactive link: doc has only inactive link in unit -> excluded
    UUID docInactive = createMaterialDoc(cohort, "cnt-inactive-unit", false);
    sections.putPlacement(cohort, "cnt-inactive-unit", new MaterialPlacement(currentUnitSection, null, 1));

    UUID unlinkedOutside = unlinkedMaterial(cohort, "unlinked-outside");
    UUID unlinkedInside = unlinkedMaterial(cohort, "unlinked-inside");
    UUID unlinkedNull = unlinkedMaterial(cohort, "unlinked-null");
    UUID unlinkedUnknown = unlinkedMaterial(cohort, "unlinked-unknown");
    sections.put(cohort, "unlinked-outside", subsequentUnitSection);
    sections.put(cohort, "unlinked-inside", currentUnitSection);
    sections.put(cohort, "unlinked-null", null);

    Set<UUID> allowedSections = Set.of(currentUnitSection);
    Set<UUID> result = sections.unitScopeDocuments(cohort, allowedSections);

    assertThat(result)
        .contains(docInUnit, docNoSection, docNoRow, docDirect, docShared,
            unlinkedInside, unlinkedNull, unlinkedUnknown)
        .doesNotContain(docSubsequent, docInactive, unlinkedOutside);
  }

  private UUID unlinkedMaterial(UUID cohort, String contentId) {
    UUID id = UUID.randomUUID();
    documents.save(new RagDocument(
        new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata(contentId + ".pdf", 100, 1, 1, "preview"),
        new RagDocument.Lifecycle(true)), "pdf".getBytes());
    jdbc.update("update llm.rag_documents set content_id = ? where id = ?", contentId, id);
    return id;
  }

  private UUID createMaterialDoc(UUID cohort, String contentId, boolean active) {
    UUID docId = UUID.randomUUID();
    RagDocument document = new RagDocument(
        new RagDocument.Identity(docId, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata(contentId + ".pdf", 100, 1, 1, "preview"),
        new RagDocument.Lifecycle(true));
    documents.save(document, "pdf".getBytes());
    documents.linkMaterial(cohort, contentId, docId, active,
        new RagMaterialDocumentPort.MaterialMetadata(contentId + ".pdf", null, null));
    return docId;
  }

}
