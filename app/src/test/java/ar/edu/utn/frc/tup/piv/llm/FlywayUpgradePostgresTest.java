package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Upgrades real PostgreSQL databases from V169 and a populated V177 to V178. */
class FlywayUpgradePostgresTest {

  @Test
  void v178UpgradesAV169DatabaseWithAuthoringTablesAndConstraints() throws Exception {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16")
            .asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      flyway(postgres, "169").migrate();

      try (Connection connection = connection(postgres);
          Statement statement = connection.createStatement()) {
        assertThat(count(statement,
            "select count(*) from information_schema.tables where table_schema = 'llm'"
                + " and table_name in ('authoring_requests', 'authoring_changesets')"))
            .isZero();
      }

      Flyway head = flyway(postgres, null);
      head.migrate();
      assertThat(head.info().current().getVersion().toString()).isEqualTo("178");

      try (Connection connection = connection(postgres);
          Statement statement = connection.createStatement()) {
        assertThat(count(statement,
            "select count(*) from information_schema.tables where table_schema = 'llm'"
                + " and table_name in ('authoring_requests', 'authoring_changesets')"))
            .isEqualTo(2);
        assertThat(constraint(statement, "function_model_config_function_check"))
            .contains("authoring");
        assertThat(constraint(statement, "course_function_model_config_function_check"))
            .contains("authoring");
        assertThat(constraint(statement, "ai_call_log_domain_check")).contains("authoring");
      }
    }
  }

  @Test
  void v178UpgradesAPopulatedV177DatabaseWithoutLosingPracticalRows() throws Exception {
    try (PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16")
            .asCompatibleSubstituteFor("postgres"))) {
      postgres.start();
      flyway(postgres, "177").migrate();
      UUID legacy = UUID.randomUUID();
      insertCallLog(postgres, legacy, "practical_grader");

      try (Connection connection = connection(postgres);
          Statement statement = connection.createStatement()) {
        assertThat(count(statement,
            "select count(*) from llm.flyway_schema_history where version = '177' and success"))
            .isEqualTo(1);
        assertThat(count(statement,
            "select count(*) from information_schema.tables where table_schema = 'llm'"
                + " and table_name = 'authoring_requests'"))
            .isZero();
      }

      Flyway head = flyway(postgres, null);
      head.migrate();
      assertThat(head.info().current().getVersion().toString()).isEqualTo("178");

      try (Connection connection = connection(postgres);
          Statement statement = connection.createStatement()) {
        assertThat(count(statement,
            "select count(*) from llm.ai_call_log where id = '" + legacy
                + "' and domain = 'practical_grader'"))
            .isEqualTo(1);
        assertThat(constraint(statement, "function_model_config_function_check"))
            .contains("practical_grader", "authoring");
        assertThat(constraint(statement, "course_function_model_config_function_check"))
            .contains("practical_grader", "authoring");
        assertThat(constraint(statement, "ai_call_log_domain_check"))
            .contains("practical_grader", "authoring");
      }

      insertCallLog(postgres, UUID.randomUUID(), "authoring");
    }
  }

  private static Flyway flyway(PostgreSQLContainer<?> postgres, String target) {
    var configuration = Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true);
    if (target != null) {
      configuration.target(target);
    }
    return configuration.load();
  }

  private static Connection connection(PostgreSQLContainer<?> postgres) throws Exception {
    return DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
  }

  private static int count(Statement statement, String sql) throws Exception {
    try (ResultSet result = statement.executeQuery(sql)) {
      result.next();
      return result.getInt(1);
    }
  }

  private static String constraint(Statement statement, String name) throws Exception {
    try (ResultSet result = statement.executeQuery(
        "select pg_get_constraintdef(c.oid) from pg_constraint c"
            + " join pg_class t on t.oid = c.conrelid"
            + " join pg_namespace n on n.oid = t.relnamespace"
            + " where n.nspname = 'llm' and c.conname = '" + name + "'")) {
      result.next();
      return result.getString(1);
    }
  }
}

  private static void insertCallLog(
      PostgreSQLContainer<?> postgres, UUID id, String domain) throws Exception {
    try (Connection connection = connection(postgres);
        PreparedStatement insert = connection.prepareStatement(
            "insert into llm.ai_call_log(id,occurred_at,function_key,provider,model,domain,"
                + "input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts)"
                + " values (?,clock_timestamp(),'SYNTHETIC','synthetic','model',?,1,2,0,0,'OK',1)")) {
      insert.setObject(1, id);
      insert.setString(2, domain);
      insert.executeUpdate();
    }
  }
