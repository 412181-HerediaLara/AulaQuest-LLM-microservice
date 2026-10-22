package ar.edu.utn.frc.tup.piv.llm;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Upgrades a real PostgreSQL database from V169 to V170. */
@EnabledIfSystemProperty(named = "integration", matches = "true")
class FlywayUpgradePostgresTest {

  @Test
  void v170UpgradesAV169DatabaseWithAuthoringTablesAndConstraints() throws Exception {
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
