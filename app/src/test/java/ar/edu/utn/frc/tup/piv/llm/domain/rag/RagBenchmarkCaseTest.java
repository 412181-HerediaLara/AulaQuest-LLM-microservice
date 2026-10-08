package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Invariantes del caso de prueba del benchmark RAG. */
class RagBenchmarkCaseTest {
  private static final UUID COHORT = UUID.randomUUID();

  @Test
  void rejectsANullIdentity() {
    assertThatThrownBy(
            () ->
                new RagBenchmarkCase(
                    null, COHORT, "consulta", UUID.randomUUID(), null, null, false, true))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("id");
  }

  @Test
  void rejectsABlankQuery() {
    assertThatThrownBy(
            () ->
                new RagBenchmarkCase(
                    UUID.randomUUID(), COHORT, "  ", UUID.randomUUID(), null, null, false, true))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("queryText");
  }

  @Test
  void rejectsAnAnswerCaseWithoutAnExpectedSource() {
    assertThatThrownBy(
            () ->
                new RagBenchmarkCase(
                    UUID.randomUUID(), COHORT, "consulta", null, null, null, false, true))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("expectAbstention");
  }

  @Test
  void acceptsAnAbstentionCaseWithoutAnExpectedSource() {
    RagBenchmarkCase item =
        new RagBenchmarkCase(
            UUID.randomUUID(), COHORT, "consulta", null, null, null, true, true);
    assertThat(item.expectAbstention()).isTrue();
    assertThat(item.active()).isTrue();
  }

  @Test
  void acceptsAnAnswerCaseNamedByDocument() {
    RagBenchmarkCase item =
        new RagBenchmarkCase(
            UUID.randomUUID(), COHORT, "consulta", null, "apunte.pdf", 2, false, true);
    assertThat(item.expectedDocumentName()).isEqualTo("apunte.pdf");
    assertThat(item.expectedPageNumber()).isEqualTo(2);
    assertThat(item.courseCohortId()).isEqualTo(COHORT);
  }

  @Test
  void exposesItsComponents() {
    UUID id = UUID.randomUUID();
    UUID documentId = UUID.randomUUID();
    RagBenchmarkCase item =
        new RagBenchmarkCase(id, COHORT, "consulta", documentId, null, 3, false, true);
    assertThat(item.id()).isEqualTo(id);
    assertThat(item.expectedDocumentId()).isEqualTo(documentId);
    assertThat(item.toString()).isNotBlank();
  }

  @Test
  void buildsTheResultAndRunRecordsDefensively() {
    List<UUID> chunks = List.of(UUID.randomUUID(), UUID.randomUUID());
    RagCaseResult result =
        new RagCaseResult(UUID.randomUUID(), "consulta", true, 1, false, false, chunks);
    assertThat(result.retrievedCount()).isEqualTo(2);
    assertThat(result.retrievedChunkIds()).containsExactlyElementsOf(chunks);
    RagBenchmarkRun run =
        new RagBenchmarkRun(
            UUID.randomUUID(),
            COHORT,
            OffsetDateTime.now(),
            1,
            1,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ONE,
            java.math.BigDecimal.ZERO,
            0,
            true,
            List.of(result));
    assertThat(run.details()).containsExactly(result);
  }
}
