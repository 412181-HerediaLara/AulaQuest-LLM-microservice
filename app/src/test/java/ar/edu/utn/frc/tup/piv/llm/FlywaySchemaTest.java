package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import java.util.ArrayList;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.testcontainers.containers.PostgreSQLContainer;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

@EnabledIfSystemProperty(named = "integration", matches = "true")
class FlywaySchemaTest {
  @Test
  void configurableReferenceScoresRejectMalformedJsonWithoutThrowing() throws Exception {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:pg16")
            .asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(postgres.getJdbcUrl(), postgres.getUsername(),
          postgres.getPassword()).schemas("llm").defaultSchema("llm").createSchemas(true)
          .load().migrate();
      try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(),
          postgres.getUsername(), postgres.getPassword());
          var statement = connection.createStatement()) {
        assertThat(one(statement, "select llm.valid_reference_scores('{\"evidence\":80}'::jsonb)"))
            .isEqualTo("t");
        assertThat(one(statement, "select llm.valid_reference_scores('[80]'::jsonb)"))
            .isEqualTo("f");
        assertThat(one(statement, "select llm.valid_reference_scores('80'::jsonb)"))
            .isEqualTo("f");
        assertThat(one(statement, "select llm.valid_reference_scores('{\"evidence\":\"80\"}'::jsonb)"))
            .isEqualTo("f");
        assertThat(one(statement, "select llm.valid_reference_scores('{\"evidence\":80.5}'::jsonb)"))
            .isEqualTo("f");
      }
    }
  }

  @Test
  void nullableSkillUsageAndCloneAuditKeysAreDeduplicatedByPostgres() throws Exception {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:pg16")
            .asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(postgres.getJdbcUrl(), postgres.getUsername(),
          postgres.getPassword()).schemas("llm").defaultSchema("llm").createSchemas(true)
          .load().migrate();
      try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(),
          postgres.getUsername(), postgres.getPassword());
          var statement = connection.createStatement()) {
        assertThat(one(statement, "select count(*) from pg_constraint c"
            + " join pg_class t on t.oid=c.conrelid join pg_index i on i.indexrelid=c.conindid"
            + " where t.relnamespace='llm'::regnamespace and c.contype='u'"
            + " and i.indnullsnotdistinct and t.relname in"
            + " ('evaluator_skill_usage_history','evaluator_skill_clone_audits')"))
            .isEqualTo("2");
      }
    }
  }

  @Test
  void personalKeyActivationsAdmitTheNewFunctionsOnePerCourseExceptTheGenerator() throws Exception {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:pg16")
            .asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(postgres.getJdbcUrl(), postgres.getUsername(),
          postgres.getPassword()).schemas("llm").defaultSchema("llm").createSchemas(true)
          .load().migrate();
      try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(),
          postgres.getUsername(), postgres.getPassword());
          var statement = connection.createStatement()) {
        // El modelo no importa acá: se apaga el chequeo de la clave foránea de la sesión.
        statement.execute("set session_replication_role = replica");
        UUID course = UUID.randomUUID();
        UUID model = UUID.randomUUID();
        for (String function : new String[] {"tutor", "moderator", "authoring", "practical_grader",
            "open_answer_grader", "agent", "evaluator", "code_agent"}) {
          statement.execute(insertActivation(UUID.randomUUID(), course, function, model));
          assertThatThrownBy(() -> statement.execute(insertActivation(UUID.randomUUID(), course, function, model)))
              .as(function).isInstanceOf(SQLException.class).hasMessageContaining("duplicate key");
        }
        statement.execute(insertActivation(UUID.randomUUID(), course, "generator", model));
        statement.execute(insertActivation(UUID.randomUUID(), course, "generator", model));
        assertThatThrownBy(() -> statement.execute(insertActivation(UUID.randomUUID(), course, "social_moderation", model)))
            .isInstanceOf(SQLException.class).hasMessageContaining("personal_key_course_activation_function_check");
      }
    }
  }

  private static String insertActivation(UUID owner, UUID course, String function, UUID model) {
    return "insert into llm.personal_key_course_activation(owner_user_id,course_cohort_id,function,"
        + "model_deployment_id,organization_id) values ('" + owner + "','" + course + "','" + function + "','"
        + model + "','a0000000-0000-4000-8000-000000000001')";
  }

  @Test
  void migratesPostgresAndArchivesV1BeforeEnforcingV2IntegrityRules() throws Exception {
    // pgvector/pgvector:pg16: V14 (EP-09, RAG) necesita la extensión `vector`, ausente en la
    // imagen postgres:16-alpine plana que se usaba hasta V13.
    try (PostgreSQLContainer<?> postgres =
        new PostgreSQLContainer<>(
            org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:pg16")
                .asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm")
          .defaultSchema("llm")
          .createSchemas(true)
          .load()
          .migrate();
      try (var connection =
              DriverManager.getConnection(
                  postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
          var statement = connection.createStatement()) {
        var tables =
            statement.executeQuery(
                "select count(*) from information_schema.tables where table_schema = 'llm'");
        tables.next();
        assertThat(tables.getInt(1)).isGreaterThanOrEqualTo(20);
        var v55Tables = statement.executeQuery(
            "select count(*) from information_schema.tables where table_schema = 'llm'"
                + " and table_name in ('evaluation_profile_snapshots',"
                + " 'deferred_evaluation_failures', 'deferred_evaluation_resumptions',"
                + " 'deferred_evaluation_policies', 'gateway_budget_policies',"
                + " 'gateway_budget_reservations')");
        v55Tables.next();
        assertThat(v55Tables.getInt(1)).isEqualTo(6);
        var v55Columns = statement.executeQuery(
            "select count(*) from information_schema.columns where table_schema = 'llm'"
                + " and table_name = 'deferred_evaluations' and column_name in"
                + " ('evaluation_kind', 'evaluation_profile_snapshot_id', 'resume_epoch',"
                + " 'lease_id', 'lease_until', 'next_attempt_at')");
        v55Columns.next();
        assertThat(v55Columns.getInt(1)).isEqualTo(6);

        // V56 (Carril A): índice único por curso-cohorte que impone en la base la
        // exclusión de cuota agregada decidida para D-158.
        var v56CohortIndex =
            statement.executeQuery(
                "select count(*) from pg_indexes where schemaname = 'llm'"
                    + " and indexname = 'gateway_budget_one_run_per_cohort_uq'");
        v56CohortIndex.next();
        assertThat(v56CohortIndex.getInt(1)).isEqualTo(1);

        // V57 (Carril A): causa tipada de diferimiento D-162. La columna admite
        // nulo para filas previas y el CHECK fija el cuarteto aprobado.
        var v57CauseColumn =
            statement.executeQuery(
                "select count(*) from information_schema.columns where table_schema = 'llm'"
                    + " and table_name = 'deferred_evaluations'"
                    + " and column_name = 'deferral_cause'");
        v57CauseColumn.next();
        assertThat(v57CauseColumn.getInt(1)).isEqualTo(1);
        var v57CauseCheck =
            statement.executeQuery(
                "select count(*) from information_schema.table_constraints"
                    + " where constraint_schema = 'llm' and table_name = 'deferred_evaluations'"
                    + " and constraint_name = 'deferred_evaluations_cause_ck'"
                    + " and constraint_type = 'CHECK'");
        v57CauseCheck.next();
        assertThat(v57CauseCheck.getInt(1)).isEqualTo(1);

        // V59 (Carril A, H5): cohorte del clon en la auditoría, para propagar
        // cross-cohorte por clon. Columna nullable (compatibilidad) con índice parcial.
        var v59Column = statement.executeQuery(
            "select count(*) from information_schema.columns where table_schema = 'llm'"
                + " and table_name = 'evaluator_skill_clone_audits'"
                + " and column_name = 'course_cohort_id'");
        v59Column.next();
        assertThat(v59Column.getInt(1)).isEqualTo(1);
        var v59Index = statement.executeQuery(
            "select count(*) from pg_indexes where schemaname = 'llm'"
                + " and indexname = 'evaluator_skill_clone_audits_cohort_idx'");
        v59Index.next();
        assertThat(v59Index.getInt(1)).isEqualTo(1);

        // V318 (evaluador sostenible, R2): evidencia del equipo en la duda; JSONB y nullable
        // porque las dudas por inestabilidad de A sola no la tienen.
        var v304Team = statement.executeQuery(
            "select data_type, is_nullable from information_schema.columns where table_schema = 'llm'"
                + " and table_name = 'evaluation_doubts' and column_name = 'team'");
        v304Team.next();
        assertThat(v304Team.getString(1)).isEqualTo("jsonb");
        assertThat(v304Team.getString(2)).isEqualTo("YES");

        // V76 (WP4-B): permitir owner_user_id NULL en gateway_budget_reservations para reservas por cohorte.
        var v76NullableOwner = statement.executeQuery(
            "select is_nullable from information_schema.columns where table_schema = 'llm'"
                + " and table_name = 'gateway_budget_reservations'"
                + " and column_name = 'owner_user_id'");
        v76NullableOwner.next();
        assertThat(v76NullableOwner.getString(1)).isEqualTo("YES");

        var legacyTables =
            statement.executeQuery(
                "select count(*) from information_schema.tables where table_schema = 'legacy_v1'"
                    + " and table_name in ('golden_sets', 'golden_set_entries', 'rubric_versions',"
                    + " 'rubric_dimensions')");
        legacyTables.next();
        assertThat(legacyTables.getInt(1)).isEqualTo(4);
        var activeLegacyTables =
            statement.executeQuery(
                "select count(*) from information_schema.tables where table_schema = 'llm' and"
                    + " table_name in ('golden_sets', 'golden_set_entries', 'rubric_versions',"
                    + " 'rubric_dimensions')");
        activeLegacyTables.next();
        assertThat(activeLegacyTables.getInt(1)).isZero();

        UUID courseId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();
        UUID rubricFamilyId = UUID.randomUUID();
        UUID rubricVersionId = UUID.randomUUID();
        statement.executeUpdate(
            "insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id,"
                + " organization_id) values ('"
                + rubricFamilyId
                + "', 'COURSE', '"
                + courseId
                + "', 'Rúbrica curso', '"
                + actorId
                + "', 'a0000000-0000-4000-8000-000000000001')");
        statement.executeUpdate(
            "insert into llm.rubric_version_v2 (id, family_id, version_no, name, state,"
                + " created_by_user_id, published_at) values ('"
                + rubricVersionId
                + "', '"
                + rubricFamilyId
                + "', 1, 'Rúbrica curso', 'PUBLISHED', '"
                + actorId
                + "', now())");
        assertThatThrownBy(
                () -> statement.executeUpdate(
                    "insert into llm.rubric_custom_dimensions (rubric_version_id, dimension_key,"
                        + " label, criterion, weight, anchors, display_order) values ('"
                        + rubricVersionId
                        + "', 'argumentacion', 'Argumentación', 'Criterio', 100, '{}'::jsonb, 0)"))
            .isInstanceOf(SQLException.class);
        assertThatThrownBy(
                () ->
                    statement.executeUpdate(
                        "update llm.rubric_version_v2 set revision = 2 where id = '"
                            + rubricVersionId
                            + "'"))
            .isInstanceOf(SQLException.class);

        UUID goldenFamilyId = UUID.randomUUID();
        UUID goldenVersionId = UUID.randomUUID();
        statement.executeUpdate(
            "insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id,"
                + " organization_id) values ('"
                + goldenFamilyId
                + "', 'COURSE', '"
                + courseId
                + "', 'Set curso', '"
                + actorId
                + "', 'a0000000-0000-4000-8000-000000000001')");
        statement.executeUpdate(
            "insert into llm.golden_set_versions (id, family_id, version_no, state,"
                + " created_by_user_id, published_at) values ('"
                + goldenVersionId
                + "', '"
                + goldenFamilyId
                + "', 1, 'PUBLISHED', '"
                + actorId
                + "', now())");
        assertThatThrownBy(
                () ->
                    statement.executeUpdate(
                        "insert into llm.golden_set_cases (golden_set_version_id, case_order,"
                            + " transcript, challenge_context, author, reference_scores) values ('"
                            + goldenVersionId
                            + "', 0, '[{\"role\":\"STUDENT\",\"content\":\"hola\"}]',"
                            + " '{\"statement\":\"x\"}', 'test', '{\"argumentacion\":80.5}')"))
            .isInstanceOf(SQLException.class);
        statement.executeUpdate(
            "insert into llm.golden_set_cases (golden_set_version_id, case_order,"
                + " transcript, challenge_context, author, reference_scores) values ('"
                + goldenVersionId
                + "', 1, '[{\"role\":\"STUDENT\",\"content\":\"hola\"}]',"
                + " '{\"statement\":\"x\"}', 'test', '{\"argumentacion\":80,\"evidencia\":0}')");
        assertThatThrownBy(
                () -> statement.executeUpdate(
                    "insert into llm.golden_set_cases (golden_set_version_id, case_order,"
                        + " transcript, challenge_context, author, reference_scores) values ('"
                        + goldenVersionId
                        + "', 2, '[{\"role\":\"STUDENT\",\"content\":\"hola\"}]',"
                        + " '{\"statement\":\"x\"}', 'test',"
                        + " '{\"argumentacion\":999999999999999999999999999999999999999999}')"))
            .isInstanceOf(SQLException.class)
            .satisfies(error -> assertThat(((SQLException) error).getSQLState()).isEqualTo("23514"));

        UUID adapterId = UUID.randomUUID();
        UUID deploymentId = UUID.randomUUID();
        statement.executeUpdate(
            "insert into llm.model_adapters (id, provider, created_by_user_id) values ('"
                + adapterId
                + "', 'test-provider', '"
                + actorId
                + "')");
        statement.executeUpdate(
            "insert into llm.model_deployments (id, adapter_id, provider_key, model_id,"
                + " model_version) values ('"
                + deploymentId
                + "', '"
                + adapterId
                + "', 'test-provider', 'test-model', '1')");
        UUID firstRunId = UUID.randomUUID();
        UUID secondRunId = UUID.randomUUID();
        statement.executeUpdate(
            "insert into llm.calibration_runs (id, course_id, rubric_version_id,"
                + " golden_set_version_id, model_deployment_id, reason, created_by_user_id) values"
                + " ('"
                + firstRunId
                + "', '"
                + courseId
                + "', '"
                + rubricVersionId
                + "', '"
                + goldenVersionId
                + "', '"
                + deploymentId
                + "', 'MANUAL', '"
                + actorId
                + "')");
        statement.executeUpdate(
            "insert into llm.calibration_runs (id, course_id, rubric_version_id,"
                + " golden_set_version_id, model_deployment_id, reason, created_by_user_id) values"
                + " ('"
                + secondRunId
                + "', '"
                + courseId
                + "', '"
                + rubricVersionId
                + "', '"
                + goldenVersionId
                + "', '"
                + deploymentId
                + "', 'MANUAL', '"
                + actorId
                + "')");
        statement.executeUpdate(
            "insert into llm.active_calibrations (course_id, calibration_run_id,"
                + " activated_by_user_id, organization_id) values ('"
                + courseId
                + "', '"
                + firstRunId
                + "', '"
                + actorId
                + "', 'a0000000-0000-4000-8000-000000000001')");
        assertThatThrownBy(
                () ->
                    statement.executeUpdate(
                        "insert into llm.active_calibrations (course_id, calibration_run_id,"
                            + " activated_by_user_id, organization_id) values ('"
                            + courseId
                            + "', '"
                            + secondRunId
                            + "', '"
                            + actorId
                            + "', 'a0000000-0000-4000-8000-000000000001')"))
            .isInstanceOf(SQLException.class);

        // H02 / T7: Verificación de persistencia real de conversations y messages
        UUID convId = UUID.randomUUID();
        statement.executeUpdate(
            "insert into llm.conversations (id, course_cohort_id, learner_id, titulo, estado,"
                + " organization_id) values ('"
                + convId
                + "', '"
                + courseId
                + "', '"
                + actorId
                + "', 'Conversación test', 'ABIERTA', 'a0000000-0000-4000-8000-000000000001')");
        UUID msgId = UUID.randomUUID();
        statement.executeUpdate(
            "insert into llm.messages (id, conversation_id, rol, contenido) values ('"
                + msgId
                + "', '"
                + convId
                + "', 'alumno', 'Duda sobre colecciones')");
        assertThatThrownBy(
                () ->
                    statement.executeUpdate(
                        "insert into llm.messages (id, conversation_id, rol, contenido) values ('"
                            + UUID.randomUUID()
                            + "', '"
                            + convId
                            + "', 'invalido', 'Test')"))
            .isInstanceOf(SQLException.class);
      }
    }
  }

  /**
   * H04·CA2/T7: crear la base desde cero dos veces deja exactamente el mismo esquema y las mismas
   * migraciones (versión + checksum). Esta rama conserva el salto entre V43 y V50.
   */
  @Test
  void fullMigrationChainIsReproducibleFromScratchAndKeepsTheIntentionalGap() throws Exception {
    String first = migrateFromScratchAndFingerprint();
    String second = migrateFromScratchAndFingerprint();
    assertThat(second).isEqualTo(first);
    assertThat(first)
        .contains(
            "versions=1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,26,27,28,29,30,31,32,33,34,35,36,37,38");
    assertThat(first).contains("39,40,41,42,43,50,51,52,53");
    assertThat(first).startsWith("versions=" + expectedMigrationVersions() + "|checksums=");
    assertThat(first)
        .contains("rubric1.0=autonomy:30,clarity:25,compliance:15,efficiency:10,progression:20");
  }

  private static String expectedMigrationVersions() throws java.io.IOException {
    var versions = new ArrayList<MigrationVersion>();
    for (var resource : new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V*__*.sql")) {
      String filename = resource.getFilename();
      assertThat(filename).isNotNull();
      versions.add(MigrationVersion.fromVersion(filename.substring(1, filename.indexOf("__")).replace('_', '.')));
    }
    assertThat(versions).isNotEmpty().doesNotHaveDuplicates();
    versions.sort(MigrationVersion::compareTo);
    return versions.stream().map(MigrationVersion::toString).collect(Collectors.joining(","));
  }

  private static String migrateFromScratchAndFingerprint() throws Exception {
    try (PostgreSQLContainer<?> postgres =
        new PostgreSQLContainer<>(
            org.testcontainers.utility.DockerImageName.parse("pgvector/pgvector:pg16")
                .asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      var flyway =
          Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"))
              .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
              .schemas("llm")
              .defaultSchema("llm")
              .createSchemas(true)
              .load();
      flyway.migrate();
      flyway.validate();
      try (var connection =
              DriverManager.getConnection(
                  postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
          var statement = connection.createStatement()) {
        return "versions="
            + one(
                statement,
                "select string_agg(version, ',' order by installed_rank) from"
                    + " llm.flyway_schema_history where version is not null and success")
            + "|checksums="
            + one(
                statement,
                "select md5(string_agg(version || ':' || checksum, ',' order by installed_rank))"
                    + " from llm.flyway_schema_history where version is not null")
            + "|columns="
            + one(
                statement,
                "select md5(string_agg(table_schema || '.' || table_name || '.' || column_name ||"
                    + " ':' || data_type || ':' || is_nullable, ',' order by table_schema,"
                    + " table_name, column_name)) from information_schema.columns where"
                    + " table_schema in ('llm', 'legacy_v1')")
            + "|rubric1.0="
            + one(
                statement,
                "select string_agg(d.code || ':' || d.weight, ',' order by d.code) from"
                    + " legacy_v1.rubric_dimensions d join legacy_v1.rubric_versions v on v.id ="
                    + " d.rubric_version_id where v.version = '1.0'");
      }
    }
  }

  private static String one(java.sql.Statement statement, String sql) throws SQLException {
    try (var rs = statement.executeQuery(sql)) {
      rs.next();
      return rs.getString(1);
    }
  }
}
