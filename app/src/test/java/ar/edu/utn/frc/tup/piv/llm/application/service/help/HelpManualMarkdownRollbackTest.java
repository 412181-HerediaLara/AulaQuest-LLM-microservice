package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help.JdbcHelpManualRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help.JdbcHelpStepImageRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpFeatureRoutePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpStepImagePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.FixedModelEmbeddingService;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpImageContent;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepDetail;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** El alta Markdown se revierte entera contra Postgres real si fallan las imágenes. */
class HelpManualMarkdownRollbackTest {

  private static final long LIMIT = 26_214_400L;

  private static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  private static HikariDataSource source;
  private static JdbcTemplate jdbc;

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

  private int count(String table) {
    return jdbc.queryForObject("SELECT COUNT(*) FROM llm." + table, Integer.class);
  }

  // Guarda las imágenes de verdad y recién después falla: prueba que el rollback las alcanza.
  private static HelpStepImagePort failingAfterWriting(HelpStepImagePort real) {
    return new HelpStepImagePort() {
      @Override
      public void saveAll(UUID manualId, List<HelpImageContent> images, List<HelpStepDetail> details) {
        real.saveAll(manualId, images, details);
        throw new IllegalStateException("fallo después de escribir");
      }

      @Override
      public List<HelpStepDetail> findByFeature(UUID manualId, String featureNumber) {
        return real.findByFeature(manualId, featureNumber);
      }

      @Override
      public Optional<HelpImageContent> findContent(UUID imageId, HelpAudience audience, UUID organizationId) {
        return real.findContent(imageId, audience, organizationId);
      }

      @Override
      public Optional<String> findSha256(UUID imageId, HelpAudience audience, UUID organizationId) {
        return real.findSha256(imageId, audience, organizationId);
      }
    };
  }

  private static HelpManualIngestionService serviceWith(HelpStepImagePort images) {
    JdbcHelpManualRepository manuals = new JdbcHelpManualRepository(jdbc);
    DataSourceTransactionManager transactions = new DataSourceTransactionManager(source);
    HelpManualLimits limits = new HelpManualLimits(LIMIT);
    return new HelpManualIngestionService(
        manuals,
        new HelpManualReader(mock(HelpPdfExtractor.class), mock(HelpManualParser.class), limits),
        new HelpManualEmbedder(mock(FixedModelEmbeddingService.class), manuals, 32, 15000L, 5000),
        new HelpManualActivator(manuals, new HelpManualContentStore(
            mock(HelpManualChunkRepositoryPort.class), mock(HelpFeatureRoutePort.class)), transactions),
        task -> { },
        new HelpMarkdownIngestion(
            new HelpManualPackageReader(limits), new HelpMarkdownManualReader(), images, transactions));
  }

  private static byte[] canonicalZip() {
    HelpManualPackage pkg = HelpMarkdownFixture.canonicalPackage();
    Map<String, byte[]> entries = new LinkedHashMap<>();
    entries.put("manual.md", pkg.markdown().getBytes(StandardCharsets.UTF_8));
    entries.putAll(pkg.images());
    return HelpMarkdownFixture.zip(entries);
  }

  @Test
  void aFailureAfterWritingImagesLeavesNoManualNorImages() {
    HelpManualIngestionService service =
        serviceWith(failingAfterWriting(new JdbcHelpStepImageRepository(jdbc)));
    HelpManualTarget target = new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null);

    assertThatThrownBy(() -> service.submit(canonicalZip(), "m.zip", target, UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class);

    assertThat(count("help_manuals")).isZero();
    assertThat(count("help_manual_images")).isZero();
    assertThat(count("help_manual_step_details")).isZero();
  }

  @Test
  void aSuccessfulUploadCommitsTheManualWithItsImages() {
    HelpManualIngestionService service = serviceWith(new JdbcHelpStepImageRepository(jdbc));
    HelpManualTarget target = new HelpManualTarget(HelpAudience.STUDENT, HelpScope.PLATFORM, null);

    service.submit(canonicalZip(), "m.zip", target, UUID.randomUUID());

    assertThat(count("help_manuals")).isEqualTo(1);
    assertThat(count("help_manual_images")).isPositive();
    assertThat(count("help_manual_step_details")).isPositive();
  }
}
