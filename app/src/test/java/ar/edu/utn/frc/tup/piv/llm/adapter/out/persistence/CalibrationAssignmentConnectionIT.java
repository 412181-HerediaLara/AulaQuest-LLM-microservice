package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

class CalibrationAssignmentConnectionIT {
  private static final PostgreSQLContainer<?> DATABASE = new PostgreSQLContainer<>(
      DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

  @BeforeAll
  static void migrateSchema() {
    DATABASE.start();
    Flyway.configure()
        .placeholders(java.util.Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001")).dataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true).load().migrate();
  }

  @AfterAll
  static void stop() {
    DATABASE.stop();
  }

  @Test
  void repeatedMigrationsReturnTheOnlyConnectionToThePool() {
    try (var source = singleConnectionPool()) {
      var jdbc = new JdbcTemplate(source);
      var repository = new ChallengeCalibrationAssignmentRepository(jdbc);
      for (int index = 0; index < 10; index++) {
        assertEquals(0, repository.migrate(UUID.randomUUID(), UUID.randomUUID(), Set.of(UUID.randomUUID())));
        assertEquals(0, source.getHikariPoolMXBean().getActiveConnections());
      }
      assertEquals(1, jdbc.queryForObject("select 1", Integer.class));
    }
  }

  @Test
  void failedMigrationUsesTheTransactionConnectionAndReleasesIt() {
    try (var source = singleConnectionPool()) {
      var jdbc = new JdbcTemplate(source);
      var repository = new ChallengeCalibrationAssignmentRepository(jdbc);
      var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
      transaction.setReadOnly(true);
      assertThrows(DataAccessException.class, () -> transaction.executeWithoutResult(status ->
          repository.migrate(UUID.randomUUID(), UUID.randomUUID(), Set.of(UUID.randomUUID()))));
      assertEquals(0, source.getHikariPoolMXBean().getActiveConnections());
      assertEquals(1, jdbc.queryForObject("select 1", Integer.class));
    }
  }

  private static HikariDataSource singleConnectionPool() {
    var config = new HikariConfig();
    config.setJdbcUrl(DATABASE.getJdbcUrl());
    config.setUsername(DATABASE.getUsername());
    config.setPassword(DATABASE.getPassword());
    config.setMaximumPoolSize(1);
    config.setMinimumIdle(0);
    config.setConnectionTimeout(1000);
    return new HikariDataSource(config);
  }
}
