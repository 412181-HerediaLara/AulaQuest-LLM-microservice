package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Formato de origen y reporte de publicación de los manuales contra Postgres real. */
class JdbcHelpManualFormatTest {

  private static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private static HikariDataSource source;
  private static JdbcTemplate jdbc;
  private static JdbcHelpManualRepository manuals;

  private static final HelpPublishReport REPORT = new HelpPublishReport(2, 1, 9, 2, List.of(
      new HelpPublishReport.Entry("SKIPPED", "FEATURE_NUMBER_INVALID", null, "Sin número", "No publicada", 14),
      new HelpPublishReport.Entry("WARNING", "IMAGE_MISSING", "15.20", "Cursos", "Falta la imagen", null)));

  @BeforeAll
  static void start() {
    DATABASE.start();
    Flyway.configure()
        .placeholders(Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
        .dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true).load().migrate();
    var config = new HikariConfig();
    config.setJdbcUrl(DATABASE.getJdbcUrl());
    config.setUsername(DATABASE.getUsername());
    config.setPassword(DATABASE.getPassword());
    source = new HikariDataSource(config);
    jdbc = new JdbcTemplate(source);
    manuals = new JdbcHelpManualRepository(jdbc);
  }

  @AfterAll
  static void stop() {
    source.close();
    DATABASE.stop();
  }

  @BeforeEach
  void clean() {
    jdbc.update("DELETE FROM llm.help_manuals");
  }

  private static HelpManual markdown(HelpManualStatus status, HelpPublishReport report) {
    return new HelpManual(UUID.randomUUID(), HelpScope.PLATFORM, null, HelpAudience.STUDENT, 1, status,
        "manual.zip", 100, 0, 0, "# Manual".getBytes(java.nio.charset.StandardCharsets.UTF_8), null,
        UUID.randomUUID(), Instant.now(), status == HelpManualStatus.ACTIVE ? Instant.now() : null,
        HelpSourceFormat.MARKDOWN, report);
  }

  @Test
  void markdownManualIsReadBackWithTheSameReportOnEveryRead() {
    HelpManual saved = manuals.save(markdown(HelpManualStatus.ACTIVE, REPORT));

    HelpManual full = manuals.findById(saved.id()).orElseThrow();
    assertThat(full.sourceFormat()).isEqualTo(HelpSourceFormat.MARKDOWN);
    assertThat(full.report()).isEqualTo(REPORT);
    assertThat(new String(full.pdfBytes(), java.nio.charset.StandardCharsets.UTF_8)).isEqualTo("# Manual");

    HelpManual summary = manuals.findSummaryById(saved.id()).orElseThrow();
    assertThat(summary.report()).isEqualTo(REPORT);
    assertThat(summary.sourceFormat()).isEqualTo(HelpSourceFormat.MARKDOWN);
    assertThat(summary.pdfBytes()).isEmpty();

    assertThat(manuals.findActive(HelpAudience.STUDENT, null).orElseThrow().report()).isEqualTo(REPORT);
    assertThat(manuals.findActiveSummary(HelpAudience.STUDENT, UUID.randomUUID()).orElseThrow().report())
        .isEqualTo(REPORT);
    assertThat(manuals.findAll(HelpAudience.STUDENT, HelpManualStatus.ACTIVE, null))
        .singleElement().satisfies(listed -> {
          assertThat(listed.report()).isEqualTo(REPORT);
          assertThat(listed.sourceFormat()).isEqualTo(HelpSourceFormat.MARKDOWN);
        });
  }

  @Test
  void reportIsStoredWithSnakeCaseKeys() {
    HelpManual saved = manuals.save(markdown(HelpManualStatus.ACTIVE, REPORT));

    String json = jdbc.queryForObject(
        "SELECT publish_report::text FROM llm.help_manuals WHERE id = ?", String.class, saved.id());
    assertThat(json).contains("\"published_features\"", "\"skipped_features\"", "\"image_count\"",
        "\"warning_count\"", "\"feature_number\"", "\"feature_title\"")
        .doesNotContain("publishedFeatures", "skippedFeatures", "imageCount", "warningCount",
            "featureNumber", "featureTitle");
    assertThat(jdbc.queryForObject(
        "SELECT jsonb_exists(publish_report, 'published_features') FROM llm.help_manuals WHERE id = ?",
        Boolean.class, saved.id())).isTrue();
    assertThat(manuals.findById(saved.id()).orElseThrow().report()).isEqualTo(REPORT);
  }

  @Test
  void pdfManualIsReadAsPdfWithoutReport() {
    HelpManual pdf = manuals.save(new HelpManual(UUID.randomUUID(), HelpScope.PLATFORM, null,
        HelpAudience.ADMIN, 1, HelpManualStatus.ACTIVE, "manual.pdf", 5, 3, 4, new byte[] {1, 2}, null,
        UUID.randomUUID(), Instant.now(), Instant.now(), HelpSourceFormat.PDF, null));

    HelpManual read = manuals.findById(pdf.id()).orElseThrow();
    assertThat(read.sourceFormat()).isEqualTo(HelpSourceFormat.PDF);
    assertThat(read.report()).isNull();
    assertThat(manuals.findSummaryById(pdf.id()).orElseThrow().sourceFormat()).isEqualTo(HelpSourceFormat.PDF);
  }

  @Test
  void markdownManualWithoutReportKeepsItsFormat() {
    HelpManual saved = manuals.save(markdown(HelpManualStatus.INDEXING, null));

    HelpManual read = manuals.findById(saved.id()).orElseThrow();
    assertThat(read.sourceFormat()).isEqualTo(HelpSourceFormat.MARKDOWN);
    assertThat(read.report()).isNull();
  }
}
