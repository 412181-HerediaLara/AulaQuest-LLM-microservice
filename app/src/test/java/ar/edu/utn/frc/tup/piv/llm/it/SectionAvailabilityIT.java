package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcGeneratorMaterialAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.MaterialSectionRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgLexicalIndexAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagDocumentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagEmbeddingDiagnostics;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagPageRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SectionAvailabilityFilter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractionRoute;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageType;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionAvailabilityWindow;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Integración real (Postgres + Flyway) del corte por ventana de disponibilidad
 * de las secciones (SDD 18, V292): la ventana llega por eventos, se guarda en
 * {@code llm.rag_section_availability} y cada lectura del RAG deja fuera el
 * material de secciones que todavía no abrieron o ya cerraron. */
class SectionAvailabilityIT extends AbstractIntegrationIT {
  private static final String TERM = "fotosintesis";

  /** Repositorios del contexto: corren con el flag apagado, como por defecto. */
  @Autowired RagDocumentRepository documents;
  @Autowired PgVectorStoreAdapter vectorStore;
  @Autowired RagEmbeddingDiagnostics diagnostics;

  private final SectionAvailabilityFilter enabled = new SectionAvailabilityFilter(true);
  private final UUID cohort = UUID.randomUUID();
  private final UUID openSection = UUID.randomUUID();
  private final UUID endedSection = UUID.randomUUID();
  private final UUID futureSection = UUID.randomUUID();
  private final UUID plainSection = UUID.randomUUID();
  private final UUID endedUnit = UUID.randomUUID();
  private final Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);

  private MaterialSectionRepository sections;
  private UUID open;
  private UUID ended;
  private UUID future;
  private UUID unknownSection;
  private UUID direct;
  private UUID shared;
  private UUID inEndedUnit;
  private UUID unlinkedEnded;

  @BeforeEach
  void seed() {
    ownCourse(cohort);
    sections = new MaterialSectionRepository(jdbc, enabled);
    window(openSection, now.minus(1, ChronoUnit.HOURS), now.plus(1, ChronoUnit.HOURS));
    window(endedSection, now.minus(2, ChronoUnit.HOURS), now.minus(1, ChronoUnit.MINUTES));
    window(futureSection, now.plus(1, ChronoUnit.MINUTES), null);
    window(endedUnit, null, now.minus(1, ChronoUnit.MINUTES));

    open = linked("abierto", openSection, null);
    ended = linked("vencido", endedSection, null);
    future = linked("futuro", futureSection, null);
    inEndedUnit = linked("unidad-vencida", plainSection, endedUnit);
    unknownSection = document("sin-seccion");
    link(unknownSection, "sin-seccion");
    direct = document("directo");
    shared = document("compartido");
    link(shared, "compartido-vencido");
    link(shared, "compartido-abierto");
    sections.putPlacement(cohort, "compartido-vencido", new MaterialPlacement(endedSection, null, null));
    sections.putPlacement(cohort, "compartido-abierto", new MaterialPlacement(openSection, null, null));
    unlinkedEnded = document("sin-enlace-vencido");
    jdbc.update("update llm.rag_documents set content_id = ? where id = ?", "sin-enlace-vencido", unlinkedEnded);
    sections.put(cohort, "sin-enlace-vencido", endedSection);
  }

  private boolean window(UUID section, Instant from, Instant until) {
    return sections.saveAvailability(new SectionAvailabilityWindow(cohort, section, from, until, now));
  }

  private UUID document(String name) {
    UUID id = UUID.randomUUID();
    documents.save(new RagDocument(
        new RagDocument.Identity(id, cohort, OffsetDateTime.now()),
        new RagDocument.Metadata(name + ".pdf", 100, 1, 1, "preview"),
        new RagDocument.Lifecycle(true)), "pdf".getBytes());
    vectorStore.indexChunks(id,
        List.of(DocumentChunk.nuevo(cohort, id, name + ".pdf", 1, 0, "la " + TERM + " en " + name)),
        List.of(new EmbeddingResult(axis(), "fake", "fake-embedding")));
    return id;
  }

  private static float[] axis() {
    float[] vector = new float[768];
    vector[0] = 1f;
    return vector;
  }

  private void link(UUID document, String contentId) {
    documents.linkMaterial(cohort, contentId, document, true,
        new RagMaterialDocumentPort.MaterialMetadata(contentId + ".pdf", null, null));
  }

  private UUID linked(String contentId, UUID section, UUID unit) {
    UUID id = document(contentId);
    link(id, contentId);
    sections.putPlacement(cohort, contentId, new MaterialPlacement(section, unit, unit == null ? null : 1));
    return id;
  }

  private Set<UUID> readable() {
    return Set.of(open, unknownSection, direct, shared);
  }

  private Set<UUID> closed() {
    return Set.of(ended, future, inEndedUnit, unlinkedEnded);
  }

  private List<UUID> all() {
    return List.of(open, ended, future, unknownSection, direct, shared, inEndedUnit, unlinkedEnded);
  }

  private static Set<UUID> ids(List<RagDocument> found) {
    return found.stream().map(RagDocument::id).collect(Collectors.toSet());
  }

  @Test
  void theActiveDocumentsOfTheCourseLeaveOutSectionsOutsideTheirWindow() {
    RagDocumentRepository filtered = new RagDocumentRepository(jdbc, organizationScope, enabled);

    assertThat(ids(filtered.findActiveByCourse(cohort))).isEqualTo(readable());
    // El docente sigue viendo todas las versiones para administrarlas.
    assertThat(ids(filtered.findAllByCourse(cohort))).containsAll(all());
  }

  @Test
  void withTheFlagOffNothingIsExcluded() {
    assertThat(ids(documents.findActiveByCourse(cohort))).containsExactlyInAnyOrderElementsOf(all());
    assertThat(new JdbcGeneratorMaterialAdapter(jdbc, SectionAvailabilityFilter.disabled()).activeDocuments(cohort)).hasSize(all().size());
    assertThat(new PgLexicalIndexAdapter(jdbc, SectionAvailabilityFilter.disabled()).searchTopK(cohort, all(), TERM, 50)).hasSize(all().size());
  }

  @Test
  void theLexicalSearchReturnsNoChunksOfClosedDocuments() {
    PgLexicalIndexAdapter lexical = new PgLexicalIndexAdapter(jdbc, enabled);

    assertThat(lexical.searchTopK(cohort, all(), TERM, 50))
        .extracting(DocumentChunk::documentId).containsExactlyInAnyOrderElementsOf(readable());
    assertThat(lexical.searchAnyTermTopK(cohort, all(), TERM + " cloroplasto", 50))
        .extracting(DocumentChunk::documentId).containsExactlyInAnyOrderElementsOf(readable());
  }

  @Test
  void theVectorSearchReturnsNoChunksOfClosedDocuments() {
    PgVectorStoreAdapter vectors = new PgVectorStoreAdapter(jdbc, diagnostics, enabled);

    assertThat(vectors.searchTopK(cohort, all(), axis(), 50))
        .extracting(DocumentChunk::documentId).containsExactlyInAnyOrderElementsOf(readable());
    assertThat(vectors.searchTopKExcludingSuspects(cohort, List.copyOf(closed()), axis(), 50)).isEmpty();
  }

  @Test
  void theGeneratorNeitherListsNorAcceptsNorReadsClosedDocuments() {
    JdbcGeneratorMaterialAdapter generator = new JdbcGeneratorMaterialAdapter(jdbc, enabled);

    assertThat(generator.activeDocuments(cohort)).extracting(MaterialDocument::id)
        .containsExactlyInAnyOrderElementsOf(readable());
    assertThat(generator.activeDocuments(cohort, all())).extracting(MaterialDocument::id)
        .containsExactlyInAnyOrderElementsOf(readable());
    assertThat(generator.fragments(cohort, open, 1, 1)).hasSize(1);
    assertThat(generator.fragments(cohort, ended, 1, 1)).isEmpty();
    assertThat(generator.fragments(cohort, future, 1, 1)).isEmpty();
  }

  @Test
  void theSectionScopesLeaveOutClosedDocumentsAndCountThemAsClosed() {
    Set<UUID> everySection = Set.of(openSection, endedSection, futureSection, plainSection);

    // Con todas las secciones disponibles para el alumno según Cursos, la ventana igual cierra.
    assertThat(sections.closedDocuments(cohort, everySection)).isEqualTo(closed());
    assertThat(sections.unitScopeDocuments(cohort, everySection)).isEqualTo(readable());
    assertThat(sections.studentDocuments(cohort, everySection)).containsExactlyInAnyOrder(open, shared);
    assertThat(sections.publicDocuments(cohort, everySection)).containsExactlyInAnyOrder(open, shared, direct);
  }

  @Test
  void theClosedDocumentsAddTheOnesCursosClosesForTheStudent() {
    // Sin ninguna sección disponible por HTTP se suma lo que ya cerraba PR #450.
    assertThat(sections.closedDocuments(cohort, Set.of())).contains(open, ended, future, inEndedUnit, unlinkedEnded)
        .doesNotContain(direct, unknownSection);
    assertThat(new MaterialSectionRepository(jdbc, SectionAvailabilityFilter.disabled())
        .closedDocuments(cohort, Set.of(openSection, endedSection, futureSection, plainSection))).isEmpty();
  }

  @Test
  void thePagesOfAClosedDocumentAreNotRead() {
    RagPageRepository pages = new RagPageRepository(jdbc, enabled);
    List<RagPage> classified = List.of(new RagPage(1, PageType.TEXT, ExtractionRoute.TEXT, 120, 0.0));
    pages.replaceAll(open, classified);
    pages.replaceAll(ended, classified);

    assertThat(pages.findByDocument(open)).hasSize(1);
    assertThat(pages.findByDocument(ended)).isEmpty();
    assertThat(new RagPageRepository(jdbc, SectionAvailabilityFilter.disabled()).findByDocument(ended)).hasSize(1);
  }

  @Test
  void theMaterialReopensWhenTheWindowChangesOrIsRemovedWithoutReindexing() {
    RagDocumentRepository filtered = new RagDocumentRepository(jdbc, organizationScope, enabled);
    Instant later = now.plusSeconds(1);

    sections.saveAvailability(new SectionAvailabilityWindow(
        cohort, endedSection, now.minus(2, ChronoUnit.HOURS), now.plus(1, ChronoUnit.HOURS), later));
    assertThat(ids(filtered.findActiveByCourse(cohort))).contains(ended, unlinkedEnded).doesNotContain(future);

    sections.saveAvailability(new SectionAvailabilityWindow(cohort, futureSection, null, null, later));
    assertThat(ids(filtered.findActiveByCourse(cohort))).contains(future).doesNotContain(inEndedUnit);
  }

  @Test
  void aWindowIsReplacedOnlyByANewerChange() {
    UUID section = UUID.randomUUID();
    Instant until = now.plus(1, ChronoUnit.DAYS);

    assertThat(window(section, null, until)).isTrue();
    assertThat(sections.saveAvailability(new SectionAvailabilityWindow(
        cohort, section, null, until.plusSeconds(60), now.minusSeconds(1)))).isFalse();
    assertThat(window(section, null, until.plusSeconds(120))).isFalse();
    assertThat(stored(section)).containsEntry("available_from", null)
        .containsEntry("organization_id", TestOrganization.ID);
    assertThat(storedInstant(section, "available_until")).isEqualTo(until);

    assertThat(sections.saveAvailability(new SectionAvailabilityWindow(
        cohort, section, now, until.plusSeconds(60), now.plusSeconds(5)))).isTrue();
    assertThat(storedInstant(section, "available_from")).isEqualTo(now);
    assertThat(storedInstant(section, "available_until")).isEqualTo(until.plusSeconds(60));
    assertThat(storedInstant(section, "changed_at")).isEqualTo(now.plusSeconds(5));
  }

  @Test
  void removingAWindowLeavesATombstoneThatRejectsOlderEvents() {
    UUID section = UUID.randomUUID();
    window(section, now, null);

    // Una baja más vieja que lo guardado no hace nada.
    assertThat(sections.saveAvailability(
        new SectionAvailabilityWindow(cohort, section, null, null, now.minusSeconds(1)))).isFalse();
    assertThat(storedInstant(section, "available_from")).isEqualTo(now);

    // Una baja más nueva deja la fila sin límites: abierta, pero con su changed_at.
    assertThat(sections.saveAvailability(
        new SectionAvailabilityWindow(cohort, section, null, null, now.plusSeconds(10)))).isTrue();
    assertThat(count(section)).isEqualTo(1);
    assertThat(stored(section)).containsEntry("available_from", null);
    assertThat(jdbc.queryForObject("select available_until is null from llm.rag_section_availability"
        + " where course_cohort_id = ? and course_section_id = ?", Boolean.class, cohort, section)).isTrue();

    // Un evento viejo que llega después de la baja (p. ej. un reenvío) no resucita la ventana.
    assertThat(sections.saveAvailability(new SectionAvailabilityWindow(
        cohort, section, now, now.plus(1, ChronoUnit.HOURS), now.plusSeconds(5)))).isFalse();
    assertThat(stored(section)).containsEntry("available_from", null);

    // Una baja repetida con el mismo instante no es un cambio.
    assertThat(sections.saveAvailability(
        new SectionAvailabilityWindow(cohort, section, null, null, now.plusSeconds(10)))).isFalse();
  }

  @Test
  void aPublishedMaterialOnlySeedsAndAnyChangeReplacesTheSeed() {
    UUID section = UUID.randomUUID();
    Instant until = now.plus(1, ChronoUnit.HOURS);

    // La siembra entra solo si la sección no tiene fila; repetirla no cambia nada.
    assertThat(sections.seedAvailability(new SectionAvailabilityWindow(cohort, section, null, until, now)))
        .isTrue();
    assertThat(sections.seedAvailability(new SectionAvailabilityWindow(
        cohort, section, null, until.plusSeconds(60), now.plusSeconds(60)))).isFalse();
    assertThat(storedInstant(section, "available_until")).isEqualTo(until);
    assertThat(stored(section)).containsEntry("organization_id", TestOrganization.ID);

    // Un cambio con un instante anterior al published_at igual reemplaza la siembra.
    assertThat(sections.saveAvailability(
        new SectionAvailabilityWindow(cohort, section, null, null, now.minus(1, ChronoUnit.DAYS)))).isTrue();
    assertThat(stored(section)).containsEntry("available_from", null);

    // Un publish reprocesado con la ventana vieja no resucita la ventana quitada.
    assertThat(sections.seedAvailability(new SectionAvailabilityWindow(
        cohort, section, null, until, now.plus(1, ChronoUnit.DAYS)))).isFalse();
    assertThat(jdbc.queryForObject("select available_until is null from llm.rag_section_availability"
        + " where course_cohort_id = ? and course_section_id = ?", Boolean.class, cohort, section)).isTrue();
  }

  @Test
  void aSectionWithATombstoneIsNotClosed() {
    UUID tombstoned = UUID.randomUUID();
    window(tombstoned, now.plus(1, ChronoUnit.HOURS), null);
    UUID document = linked("tombstone", tombstoned, null);
    RagDocumentRepository filtered = new RagDocumentRepository(jdbc, organizationScope, enabled);
    assertThat(ids(filtered.findActiveByCourse(cohort))).doesNotContain(document);

    sections.saveAvailability(new SectionAvailabilityWindow(cohort, tombstoned, null, null, now.plusSeconds(1)));

    assertThat(ids(filtered.findActiveByCourse(cohort))).contains(document);
  }

  private Map<String, Object> stored(UUID section) {
    return jdbc.queryForMap(
        "select available_from, organization_id from llm.rag_section_availability"
            + " where course_cohort_id = ? and course_section_id = ?", cohort, section);
  }

  private Instant storedInstant(UUID section, String column) {
    return jdbc.queryForObject(
        "select " + column + " from llm.rag_section_availability"
            + " where course_cohort_id = ? and course_section_id = ?",
        (rs, n) -> rs.getTimestamp(1).toInstant(), cohort, section);
  }

  private int count(UUID section) {
    return jdbc.queryForObject(
        "select count(*) from llm.rag_section_availability where course_cohort_id = ?"
            + " and course_section_id = ?", Integer.class, cohort, section);
  }
}
