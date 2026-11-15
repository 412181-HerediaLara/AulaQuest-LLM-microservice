package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.JdbcGeneratorMaterialAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.SectionAvailabilityFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Historia 5362: el adaptador lee del RAG solo lo activo, de la cohorte y utilizable. */
class JdbcGeneratorMaterialAdapterIT extends AbstractIntegrationIT {

  private final UUID cohort = UUID.randomUUID();
  private JdbcGeneratorMaterialAdapter adapter;

  @BeforeEach
  void createAdapter() {
    adapter = new JdbcGeneratorMaterialAdapter(jdbc, SectionAvailabilityFilter.disabled());
  }

  private UUID document(UUID cohortId, String name, int pages, boolean active) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rag_documents (id, course_cohort_id, file_name, file_size_bytes, page_count,"
            + " chunk_count, active) values (?, ?, ?, 10, ?, 0, ?)",
        id, cohortId, name, pages, active);
    return id;
  }

  private UUID chunk(UUID documentId, String name, int page, int index, boolean suspect) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rag_chunks (id, document_id, document_name, page_number, chunk_index, content,"
            + " instruction_suspect) values (?, ?, ?, ?, ?, ?, ?)",
        id, documentId, name, page, index, "texto " + index, suspect);
    return id;
  }

  @Test
  @DisplayName("lista solo los documentos activos de la cohorte, por nombre")
  void listsOnlyActiveDocumentsOfTheCohort() {
    document(cohort, "b.pdf", 4, true);
    document(cohort, "a.pdf", 2, true);
    document(cohort, "retirado.pdf", 9, false);
    document(UUID.randomUUID(), "ajeno.pdf", 5, true);

    List<MaterialDocument> documents = adapter.activeDocuments(cohort);

    assertThat(documents).extracting(MaterialDocument::name).containsExactly("a.pdf", "b.pdf");
    assertThat(documents).extracting(MaterialDocument::pageCount).containsExactly(2, 4);
  }

  @Test
  @DisplayName("al resolver los elegidos omite los retirados y los de otra cohorte")
  void resolvesOnlyActiveChosenDocuments() {
    UUID active = document(cohort, "a.pdf", 3, true);
    UUID retired = document(cohort, "r.pdf", 3, false);
    UUID foreign = document(UUID.randomUUID(), "x.pdf", 3, true);

    List<MaterialDocument> found = adapter.activeDocuments(cohort, List.of(active, retired, foreign));

    assertThat(found).extracting(MaterialDocument::id).containsExactly(active);
  }

  @Test
  @DisplayName("los elegidos salen ordenados por nombre y sin repetir, y una lista vacía no consulta")
  void chosenDocumentsComeInStableOrderWithoutDuplicates() {
    UUID second = document(cohort, "b.pdf", 3, true);
    UUID first = document(cohort, "a.pdf", 3, true);

    List<MaterialDocument> found =
        adapter.activeDocuments(cohort, List.of(second, first, second, first));

    assertThat(found).extracting(MaterialDocument::id).containsExactly(first, second);
    assertThat(adapter.activeDocuments(cohort, List.of())).isEmpty();
  }

  @Test
  @DisplayName("los fragmentos respetan el rango, el orden y excluyen los sospechosos")
  void fragmentsRespectRangeOrderAndSuspects() {
    UUID doc = document(cohort, "a.pdf", 5, true);
    chunk(doc, "a.pdf", 3, 2, false);
    chunk(doc, "a.pdf", 2, 1, false);
    chunk(doc, "a.pdf", 2, 0, false);
    chunk(doc, "a.pdf", 2, 5, true);
    chunk(doc, "a.pdf", 5, 9, false);

    var fragments = adapter.fragments(cohort, doc, 2, 3);

    assertThat(fragments).extracting(f -> f.chunkIndex()).containsExactly(0, 1, 2);
    assertThat(fragments).allSatisfy(f -> assertThat(f.documentName()).isEqualTo("a.pdf"));
  }

  @Test
  @DisplayName("un documento retirado o de otra cohorte no entrega fragmentos")
  void noFragmentsFromRetiredOrForeignDocuments() {
    UUID retired = document(cohort, "r.pdf", 3, false);
    chunk(retired, "r.pdf", 1, 0, false);
    UUID foreign = document(UUID.randomUUID(), "x.pdf", 3, true);
    chunk(foreign, "x.pdf", 1, 0, false);

    assertThat(adapter.fragments(cohort, retired, 1, 3)).isEmpty();
    assertThat(adapter.fragments(cohort, foreign, 1, 3)).isEmpty();
  }

  @Test
  @DisplayName("sin evaluaciones aprobadas no hay fragmentos usados")
  void noUsedFragmentsWithoutApprovedDrafts() {
    assertThat(adapter.usedFragmentIds(cohort)).isEqualTo(Set.of());
  }
}
