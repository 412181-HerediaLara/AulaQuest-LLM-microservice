package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagBenchmarkRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagCaseResult;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/** Integración real (Postgres) de la persistencia del benchmark RAG: casos y
 * corridas con su detalle, incluido el arreglo {@code uuid[]}.
 */
class RagBenchmarkRepositoryIT extends AbstractIntegrationIT {
  @Autowired RagBenchmarkRepository repository;

  @Test
  void persistsAndReadsBackBenchmarkCases() {
    UUID cohort = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", cohort,
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
    RagBenchmarkCase answer =
        new RagBenchmarkCase(
            UUID.randomUUID(), cohort, "consulta", UUID.randomUUID(), null, 3, false, true);
    RagBenchmarkCase abstention =
        new RagBenchmarkCase(UUID.randomUUID(), cohort, "capciosa", null, null, null, true, true);
    repository.saveCase(answer);
    repository.saveCase(abstention);

    var active = repository.findActiveCases(cohort);
    assertThat(active).hasSize(2);
    assertThat(repository.findCaseById(answer.id()))
        .get()
        .satisfies(
            stored -> {
              assertThat(stored.queryText()).isEqualTo("consulta");
              assertThat(stored.expectedPageNumber()).isEqualTo(3);
              assertThat(stored.expectAbstention()).isFalse();
            });
    assertThat(repository.findCaseById(abstention.id()))
        .get()
        .extracting(RagBenchmarkCase::expectAbstention)
        .isEqualTo(true);
    assertThat(repository.findActiveCases(UUID.randomUUID())).isEmpty();
  }

  @Test
  void ordersCasesWithTheSameCreationTimeById() {
    UUID cohort = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", cohort,
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
    UUID lower = UUID.fromString("00000000-0000-0000-0000-000000000001");
    UUID higher = UUID.fromString("00000000-0000-0000-0000-000000000002");
    insertCaseWithCreatedAt(higher, cohort, "segunda");
    insertCaseWithCreatedAt(lower, cohort, "primera");

    assertThat(repository.findActiveCases(cohort))
        .extracting(RagBenchmarkCase::id)
        .containsExactly(lower, higher);
  }

  private void insertCaseWithCreatedAt(UUID id, UUID cohort, String query) {
    jdbc.update(
        "insert into llm.rag_benchmark_cases (id, course_cohort_id, query_text,"
            + " expect_abstention, active, created_at)"
            + " values (?, ?, ?, true, true, timestamp with time zone '2026-01-01 00:00:00+00')",
        id,
        cohort,
        query);
  }

  @Test
  void rejectsADuplicateCaseForTheSameCohortAndQuery() {
    UUID cohort = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", cohort,
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
    RagBenchmarkCase first =
        new RagBenchmarkCase(
            UUID.randomUUID(), cohort, "consulta repetida", UUID.randomUUID(), null, null, false,
            true);
    repository.saveCase(first);
    RagBenchmarkCase duplicate =
        new RagBenchmarkCase(
            UUID.randomUUID(), cohort, "consulta repetida", UUID.randomUUID(), null, null, false,
            true);
    assertThatThrownBy(() -> repository.saveCase(duplicate))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void persistsAndReadsBackARunWithItsDetail() {
    UUID cohort = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", cohort,
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
    UUID firstChunk = UUID.randomUUID();
    UUID secondChunk = UUID.randomUUID();
    RagBenchmarkRun run =
        new RagBenchmarkRun(
            UUID.randomUUID(),
            cohort,
            OffsetDateTime.now(),
            2,
            1,
            new BigDecimal("0.5000"),
            new BigDecimal("0.5000"),
            new BigDecimal("0.5000"),
            0,
            false,
            List.of(
                new RagCaseResult(
                    UUID.randomUUID(),
                    "consulta",
                    true,
                    1,
                    false,
                    false,
                    List.of(firstChunk, secondChunk)),
                new RagCaseResult(
                    UUID.randomUUID(), "otra", false, 0, true, false, List.of())));

    repository.saveRun(run, null);

    RagBenchmarkRun stored = repository.findRunById(run.id()).orElseThrow();
    assertThat(stored.courseCohortId()).isEqualTo(cohort);
    assertThat(stored.totalCases()).isEqualTo(2);
    assertThat(stored.successfulCases()).isEqualTo(1);
    assertThat(stored.recallAt3()).isEqualByComparingTo(new BigDecimal("0.5000"));
    assertThat(stored.kpiAchieved()).isFalse();
    assertThat(stored.details()).hasSize(2);
    assertThat(stored.details().get(0).queryText()).isEqualTo("consulta");
    assertThat(stored.details().get(1).queryText()).isEqualTo("otra");
    assertThat(stored.details())
        .anySatisfy(
            detail -> {
              assertThat(detail.success()).isTrue();
              assertThat(detail.rankFound()).isEqualTo(1);
              assertThat(detail.retrievedChunkIds())
                  .containsExactlyInAnyOrder(firstChunk, secondChunk);
            })
        .anySatisfy(
            detail -> {
              assertThat(detail.abstained()).isTrue();
              assertThat(detail.retrievedChunkIds()).isEmpty();
            });
    assertThat(repository.findRunById(UUID.randomUUID())).isEmpty();
  }

  @Test
  void readsADetailWhoseChunkArrayIsNull() {
    UUID cohort = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", cohort,
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
    UUID runId = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rag_benchmark_runs (id, course_cohort_id, executed_at, total_cases,"
            + " successful_cases, recall_at_3, citation_rate, abstention_rate,"
            + " cross_cohort_violations, kpi_achieved) values (?, ?, now(), 0, 0, 0, 0, 0, 0,"
            + " false)",
        runId,
        cohort);
    jdbc.update(
        "insert into llm.rag_benchmark_case_results (run_id, case_id, query_text, success,"
            + " rank_found, abstained, cross_cohort_violation, retrieved_chunk_ids, position)"
            + " values (?, ?, ?, false, 0, false, false, null, 0)",
        runId,
        UUID.randomUUID(),
        "consulta");
    RagBenchmarkRun stored = repository.findRunById(runId).orElseThrow();
    assertThat(stored.details())
        .singleElement()
        .satisfies(detail -> assertThat(detail.retrievedChunkIds()).isEmpty());
  }

  @Test
  void theIdempotencyKeyIsUniqueAndRetrievable() {
    UUID cohort = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)", cohort,
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
    RagBenchmarkRun run = emptyRun(cohort);
    repository.saveRun(run, "key-abc");

    assertThat(repository.findRunByIdempotencyKey("key-abc"))
        .get()
        .extracting(RagBenchmarkRun::id)
        .isEqualTo(run.id());
    assertThat(repository.findRunByIdempotencyKey(null)).isEmpty();
    assertThat(repository.findRunByIdempotencyKey("   ")).isEmpty();

    // El índice único parcial de V154 impide dos corridas con la misma clave.
    RagBenchmarkRun duplicate = emptyRun(cohort);
    assertThatThrownBy(() -> repository.saveRun(duplicate, "key-abc"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private static RagBenchmarkRun emptyRun(UUID cohort) {
    return new RagBenchmarkRun(
        UUID.randomUUID(),
        cohort,
        OffsetDateTime.now(),
        0,
        0,
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        0,
        false,
        List.of());
  }
}
