package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagBenchmarkPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagCaseResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Persistencia JDBC del benchmarking RAG (LLM-EP09-H08): casos de prueba y
 * corridas con su detalle. Se usa directo, sin puerto, como {@code
 * CalibrationRunRepository} — que también agrupa corrida y resultados por caso
 * en una sola clase, en vez de los dos adapters que bosquejó el enunciado. Las
 * queries van al esquema {@code llm}.
 */
@Repository
public class RagBenchmarkRepository implements RagBenchmarkPort {
  /** Prefijo común de los SELECT de este repositorio. */
  private static final String SELECT = "select ";

  /** Columnas de un caso de prueba. */
  private static final String CASE_COLUMNS =
      "id, course_cohort_id, query_text, expected_document_id, expected_document_name,"
          + " expected_page_number, expect_abstention, active";

  /** Cabecera del agregado de una corrida. */
  private static final String RUN_COLUMNS =
      "id, course_cohort_id, executed_at, total_cases, successful_cases, recall_at_3,"
          + " citation_rate, abstention_rate, cross_cohort_violations, kpi_achieved";

  /** Detalle de un caso evaluado. */
  private static final String DETAIL_COLUMNS =
      "case_id, query_text, success, rank_found, abstained, cross_cohort_violation,"
          + " retrieved_chunk_ids";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio.
   * @param organizationsParam organización del pedido */
  public RagBenchmarkRepository(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** @param item caso de prueba a persistir
   * @return el mismo caso persistido */
  @Override
  public RagBenchmarkCase saveCase(RagBenchmarkCase item) {
    jdbc.update(
        "insert into llm.rag_benchmark_cases (id, course_cohort_id, query_text,"
            + " expected_document_id, expected_document_name, expected_page_number,"
            + " expect_abstention, active) values (?, ?, ?, ?, ?, ?, ?, ?)",
        item.id(),
        item.courseCohortId(),
        item.queryText(),
        item.expectedDocumentId(),
        item.expectedDocumentName(),
        item.expectedPageNumber(),
        item.expectAbstention(),
        item.active());
    return item;
  }

  /** @param courseCohortId cohorte a consultar
   * @return los casos activos de la cohorte, más recientes primero y desempatando
   *     por id para que el orden sea determinista */
  @Override
  public List<RagBenchmarkCase> findActiveCases(UUID courseCohortId) {
    return jdbc.query(
        SELECT + CASE_COLUMNS + " from llm.rag_benchmark_cases where course_cohort_id = ? and"
            + " active = true order by created_at desc, id",
        (rs, rowNum) -> caseRow(rs),
        courseCohortId);
  }

  /** @param id caso a buscar
   * @return el caso si existe */
  public Optional<RagBenchmarkCase> findCaseById(UUID id) {
    return jdbc
        .query(
            SELECT + CASE_COLUMNS + " from llm.rag_benchmark_cases where id = ? and organization_id = ?",
            (rs, rowNum) -> caseRow(rs),
            id, organizations.organizationFilter())
        .stream()
        .findFirst();
  }

  /** Persiste una corrida completa (cabecera + detalle) en una transacción.
   * @param run corrida a persistir
   * @param idempotencyKey clave de idempotencia de la corrida, o {@code null} */
  @Transactional
  @Override
  public void saveRun(RagBenchmarkRun run, String idempotencyKey) {
    jdbc.update(
        "insert into llm.rag_benchmark_runs (id, course_cohort_id, executed_at, total_cases,"
            + " successful_cases, recall_at_3, citation_rate, abstention_rate,"
            + " cross_cohort_violations, kpi_achieved, idempotency_key)"
            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        run.id(),
        run.courseCohortId(),
        run.executedAt(),
        run.totalCases(),
        run.successfulCases(),
        run.recallAt3(),
        run.citationRate(),
        run.abstentionRate(),
        run.crossCohortViolations(),
        run.kpiAchieved(),
        idempotencyKey);
    for (int order = 0; order < run.details().size(); order++) {
      RagCaseResult detail = run.details().get(order);
      int position = order;
      jdbc.update(
          connection -> {
            java.sql.PreparedStatement statement =
                connection.prepareStatement(
                    "insert into llm.rag_benchmark_case_results (run_id, case_id, query_text,"
                        + " success, rank_found, abstained, cross_cohort_violation,"
                        + " retrieved_chunk_ids, position) values (?, ?, ?, ?, ?, ?, ?, ?, ?)");
            int index = 1;
            statement.setObject(index++, run.id());
            statement.setObject(index++, detail.caseId());
            statement.setString(index++, detail.queryText());
            statement.setBoolean(index++, detail.success());
            statement.setInt(index++, detail.rankFound());
            statement.setBoolean(index++, detail.abstained());
            statement.setBoolean(index++, detail.crossCohortViolation());
            statement.setArray(
                index++, connection.createArrayOf("uuid", detail.retrievedChunkIds().toArray()));
            statement.setInt(index, position);
            return statement;
          });
    }
  }

  /** @param id corrida a buscar
   * @return la corrida con su detalle si existe */
  @Override
  public Optional<RagBenchmarkRun> findRunById(UUID id) {
    return jdbc
        .query(
            SELECT + RUN_COLUMNS + " from llm.rag_benchmark_runs where id = ? and organization_id = ?",
            (rs, rowNum) -> runRow(rs),
            id, organizations.organizationFilter())
        .stream()
        .findFirst()
        .map(this::withDetails);
  }

  /** @param idempotencyKey clave de idempotencia de una corrida
   * @return la corrida persistida con esa clave, si existe */
  @Override
  public Optional<RagBenchmarkRun> findRunByIdempotencyKey(String idempotencyKey) {
    if (idempotencyKey == null || idempotencyKey.isBlank()) {
      return Optional.empty();
    }
    return jdbc
        .query(
            SELECT + RUN_COLUMNS + " from llm.rag_benchmark_runs where idempotency_key = ?"
                + " and organization_id = ?",
            (rs, rowNum) -> runRow(rs),
            idempotencyKey, organizations.organizationFilter())
        .stream()
        .findFirst()
        .map(this::withDetails);
  }

  /** @param base cabecera de la corrida
   * @return la corrida con su detalle por caso */
  private RagBenchmarkRun withDetails(RagBenchmarkRun base) {
    List<RagCaseResult> details =
        jdbc.query(
            SELECT + DETAIL_COLUMNS
                + " from llm.rag_benchmark_case_results where run_id = ? order by position,"
                + " case_id",
            (rs, rowNum) -> detailRow(rs),
            base.id());
    return new RagBenchmarkRun(
        base.id(),
        base.courseCohortId(),
        base.executedAt(),
        base.totalCases(),
        base.successfulCases(),
        base.recallAt3(),
        base.citationRate(),
        base.abstentionRate(),
        base.crossCohortViolations(),
        base.kpiAchieved(),
        details);
  }

  private static RagBenchmarkCase caseRow(ResultSet rs) throws SQLException {
    return new RagBenchmarkCase(
        rs.getObject("id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class),
        rs.getString("query_text"),
        rs.getObject("expected_document_id", UUID.class),
        rs.getString("expected_document_name"),
        rs.getObject("expected_page_number", Integer.class),
        rs.getBoolean("expect_abstention"),
        rs.getBoolean("active"));
  }

  private static RagBenchmarkRun runRow(ResultSet rs) throws SQLException {
    return new RagBenchmarkRun(
        rs.getObject("id", UUID.class),
        rs.getObject("course_cohort_id", UUID.class),
        rs.getObject("executed_at", OffsetDateTime.class),
        rs.getInt("total_cases"),
        rs.getInt("successful_cases"),
        rs.getBigDecimal("recall_at_3"),
        rs.getBigDecimal("citation_rate"),
        rs.getBigDecimal("abstention_rate"),
        rs.getInt("cross_cohort_violations"),
        rs.getBoolean("kpi_achieved"),
        List.of());
  }

  private static RagCaseResult detailRow(ResultSet rs) throws SQLException {
    return new RagCaseResult(
        rs.getObject("case_id", UUID.class),
        rs.getString("query_text"),
        rs.getBoolean("success"),
        rs.getInt("rank_found"),
        rs.getBoolean("abstained"),
        rs.getBoolean("cross_cohort_violation"),
        readIds(rs));
  }

  private static List<UUID> readIds(ResultSet rs) throws SQLException {
    java.sql.Array array = rs.getArray("retrieved_chunk_ids");
    if (array == null) {
      return List.of();
    }
    Object raw = array.getArray();
    if (!(raw instanceof Object[] values)) {
      return List.of();
    }
    List<UUID> ids = new java.util.ArrayList<>(values.length);
    for (Object value : values) {
      if (value != null) {
        ids.add((UUID) value);
      }
    }
    return List.copyOf(ids);
  }
}
