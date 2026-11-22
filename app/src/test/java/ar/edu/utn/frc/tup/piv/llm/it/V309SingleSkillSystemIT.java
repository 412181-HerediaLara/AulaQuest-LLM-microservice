package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Migración V309 sobre una base con filas legacy: adjuntos a la última versión publicada,
 * versión fijada que se conserva, filas inactivas sin adjunto, metadatos al artefacto y
 * eliminación de las tablas legacy.
 */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class V309SingleSkillSystemIT {

  private static final String ORG = "a0000000-0000-4000-8000-000000000001";

  @Test
  void migratesLegacyCourseSkillsToVersionedAttachmentsAndDropsLegacyTables() {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      JdbcTemplate jdbc = jdbc(postgres);
      flyway(postgres, "290").migrate();

      UUID courseA = UUID.randomUUID();
      UUID courseB = UUID.randomUUID();
      // Skill legacy nueva, sin artefacto: V309 la crea con su versión 1.
      jdbc.update("insert into llm.evaluator_skills (skill_key, name, description, tool_type,"
          + " system_instruction, enabled_by_default, execution_order, organization_id)"
          + " values ('it-v260-a', 'Skill A', 'desc A', 'STATIC_ANALYSIS', 'instr-a', false, 2, ?::uuid)",
          ORG);
      jdbc.update("insert into llm.evaluator_skills (skill_key, name, description, tool_type,"
          + " system_instruction, enabled_by_default, organization_id)"
          + " values ('it-v260-b', 'Skill B', 'desc B', 'STATIC_ANALYSIS', 'instr-b', false, ?::uuid)",
          ORG);
      // code_quality ya tiene artefacto (V100) y una versión 2 publicada antes de migrar.
      UUID codeQualityV1 = versionOf(jdbc, "code_quality", 1);
      jdbc.update("insert into llm.evaluator_skill_versions (artifact_id, version_number,"
          + " content_markdown, content_hash, state)"
          + " select artifact_id, 2, 'cq v2', ?, 'AVAILABLE' from llm.evaluator_skill_artifacts"
          + " where skill_key = 'code_quality'", "0".repeat(64));
      UUID codeQualityV2 = versionOf(jdbc, "code_quality", 2);

      // Curso A: code_quality y it-v260-a activas; student_autonomy inactiva; it-v260-b inactiva.
      jdbc.update("insert into llm.course_evaluator_skills (course_id, skill_key, is_active,"
          + " organization_id) values"
          + " (?, 'code_quality', true, ?::uuid), (?, 'it-v260-a', true, ?::uuid),"
          + " (?, 'student_autonomy', false, ?::uuid), (?, 'it-v260-b', false, ?::uuid)",
          courseA, ORG, courseA, ORG, courseA, ORG, courseA, ORG);
      // Curso B: code_quality activa, pero ya tiene un adjunto activo a la versión 1 (fijada).
      jdbc.update("insert into llm.course_evaluator_skills (course_id, skill_key, is_active,"
          + " organization_id) values (?, 'code_quality', true, ?::uuid)", courseB, ORG);
      jdbc.update("insert into llm.evaluator_skill_attachments (course_id, skill_version_id, is_active,"
          + " execution_order) values (?, ?, true, 0)", courseB, codeQualityV1);

      flyway(postgres).migrate();

      // Curso A: la activa queda adjunta a la última versión AVAILABLE del artefacto.
      assertThat(jdbc.queryForList("select skill_version_id from llm.evaluator_skill_attachments"
          + " where course_id = ? and challenge_id is null and is_active = true and skill_version_id = ?",
          UUID.class, courseA, codeQualityV2)).hasSize(1);
      assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_skill_attachments att"
          + " join llm.evaluator_skill_versions v on v.skill_version_id = att.skill_version_id"
          + " join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id"
          + " where att.course_id = ? and att.is_active and a.skill_key = 'it-v260-a'",
          Integer.class, courseA)).isEqualTo(1);
      // La inactiva no genera adjunto.
      assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_skill_attachments att"
          + " join llm.evaluator_skill_versions v on v.skill_version_id = att.skill_version_id"
          + " join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id"
          + " where att.course_id = ? and a.skill_key in ('student_autonomy', 'it-v260-b')",
          Integer.class, courseA)).isZero();

      // Curso B: el adjunto versionado fijado se conserva; no se duplica con la fila legacy.
      assertThat(jdbc.queryForList("select skill_version_id from llm.evaluator_skill_attachments"
          + " where course_id = ? and is_active = true", UUID.class, courseB))
          .containsExactly(codeQualityV1);

      // Metadatos del catálogo sobre el artefacto.
      assertThat(jdbc.queryForObject("select name || '|' || tool_type || '|' || execution_order"
          + " || '|' || organization_id from llm.evaluator_skill_artifacts where skill_key = 'it-v260-a'",
          String.class)).isEqualTo("Skill A|STATIC_ANALYSIS|2|" + ORG);
      assertThat(jdbc.queryForObject("select content_markdown from llm.evaluator_skill_versions v"
          + " join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id"
          + " where a.skill_key = 'it-v260-a' and v.version_number = 1", String.class))
          .isEqualTo("instr-a");

      // Las tablas legacy ya no existen.
      assertThat(jdbc.queryForObject("select count(*) from information_schema.tables"
          + " where table_schema = 'llm' and table_name in ('evaluator_skills',"
          + " 'course_evaluator_skills', 'evaluator_skill_favorites', 'evaluator_skill_tags')",
          Integer.class)).isZero();
      assertThat(Integer.parseInt(flyway(postgres).info().current().getVersion().getVersion())).isGreaterThanOrEqualTo(269);
    }
  }

  private static UUID versionOf(JdbcTemplate jdbc, String skillKey, int versionNumber) {
    return jdbc.queryForObject("select v.skill_version_id from llm.evaluator_skill_versions v"
        + " join llm.evaluator_skill_artifacts a on a.artifact_id = v.artifact_id"
        + " where a.skill_key = ? and v.version_number = ?", UUID.class, skillKey, versionNumber);
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres) {
    return flyway(postgres, null);
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var configuration = Flyway.configure()
        .placeholders(Map.of("existing_data_organization_id", ORG))
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true);
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }

  private static JdbcTemplate jdbc(PostgreSQLContainer<?> postgres) {
    return new JdbcTemplate(new DriverManagerDataSource(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
  }
}
