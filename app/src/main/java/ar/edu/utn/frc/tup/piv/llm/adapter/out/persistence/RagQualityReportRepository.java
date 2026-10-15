package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagQualityReportPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia JDBC del reporte de calidad de la ingesta (`rag_quality_reports`,
 * HU #3989, tarea 3995). */
@Repository
public class RagQualityReportRepository implements RagQualityReportPort {

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public RagQualityReportRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @param report reporte a persistir */
  @Override
  public void save(QualityReport report) {
    jdbc.update(
        "insert into llm.rag_quality_reports (document_id, course_cohort_id, content_id, version,"
            + " pages, chars_per_page_avg, non_printable_ratio, pages_without_text,"
            + " threshold_value, passed) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        report.documentId(),
        report.courseCohortId(),
        report.contentId(),
        report.version(),
        report.pages(),
        report.charsPerPageAvg(),
        report.nonPrintableRatio(),
        report.pagesWithoutText(),
        report.thresholdValue(),
        report.passed());
  }

  /** @param documentId documento a consultar
   * @return el último reporte del documento, si existe */
  @Override
  public Optional<QualityReport> findLatestByDocument(UUID documentId) {
    return jdbc
        .query(
            "select document_id, course_cohort_id, content_id, version, pages,"
                + " chars_per_page_avg, non_printable_ratio, pages_without_text,"
                + " threshold_value, passed, created_at from llm.rag_quality_reports"
                + " where document_id = ? order by created_at desc limit 1",
            (rs, row) ->
                new QualityReport(
                    rs.getObject("document_id", UUID.class),
                    rs.getObject("course_cohort_id", UUID.class),
                    rs.getString("content_id"),
                    rs.getInt("version"),
                    rs.getInt("pages"),
                    rs.getDouble("chars_per_page_avg"),
                    rs.getDouble("non_printable_ratio"),
                    rs.getInt("pages_without_text"),
                    rs.getInt("threshold_value"),
                    rs.getBoolean("passed"),
                    rs.getObject("created_at", OffsetDateTime.class)),
            documentId)
        .stream()
        .findFirst();
  }
}
