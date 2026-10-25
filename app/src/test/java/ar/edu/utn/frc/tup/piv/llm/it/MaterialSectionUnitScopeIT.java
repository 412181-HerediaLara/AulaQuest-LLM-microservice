package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MaterialSectionRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.OffsetDateTime;
import java.util.Map;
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
}
