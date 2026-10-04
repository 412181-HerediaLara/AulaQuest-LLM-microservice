package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.configuration.PgVectorRequiredCallback;
import java.sql.DriverManager;
import java.sql.ResultSet;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.callback.Event;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** pgvector es obligatorio: sin la extensión, llm-service no migra ni arranca. */
class PgVectorRequiredIT {

  @Test
  @DisplayName(
      "Dado PostgreSQL sin pgvector, cuando el servicio intenta migrar, entonces se detiene con un"
          + " mensaje claro y no aplica ninguna migración")
  void refusesToStartWithoutPgvector() throws Exception {
    try (PostgreSQLContainer<?> postgres = container("postgres:16-alpine")) {
      postgres.start();

      assertThatThrownBy(() -> flyway(postgres).migrate())
          .isInstanceOf(FlywayException.class)
          .hasMessageContaining("requiere PostgreSQL con la extensión pgvector")
          .hasMessageContaining("pgvector/pgvector:pg16");

      try (var connection =
              DriverManager.getConnection(
                  postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
          var statement = connection.createStatement();
          ResultSet rs = statement.executeQuery("select to_regclass('llm.rubric_versions')")) {
        rs.next();
        assertThat(rs.getString(1)).as("no se aplicó ninguna migración").isNull();
      }
    }
  }

  @Test
  @DisplayName(
      "Dado PostgreSQL con pgvector, cuando el servicio migra, entonces aplica la cadena completa")
  void migratesWithPgvector() {
    try (PostgreSQLContainer<?> postgres = container("pgvector/pgvector:pg16")) {
      postgres.start();

      Flyway flyway = flyway(postgres);
      flyway.migrate();
      flyway.validate();

<<<<<<< HEAD
      assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("53");
      // Lo que el nombre del test afirma: la cadena completa, no solo la última
      // versión conocida. Si esto no, el literal de arriba de nada serviría.
      assertThat(flyway.info().pending()).isEmpty();
=======
      var all = flyway.info().all();
      assertThat(flyway.info().pending()).as("no quedan migraciones sin aplicar").isEmpty();
      assertThat(flyway.info().current().getVersion())
          .as("la base quedó en la última migración del classpath")
          .isEqualTo(all[all.length - 1].getVersion());
>>>>>>> develop
    }
  }

  @Test
  @DisplayName("El chequeo solo corre antes de migrar")
  void runsOnlyBeforeMigrate() {
    var callback = new PgVectorRequiredCallback();
    assertThat(callback.supports(Event.BEFORE_MIGRATE, null)).isTrue();
    assertThat(callback.supports(Event.AFTER_MIGRATE, null)).isFalse();
    assertThat(callback.canHandleInTransaction(Event.BEFORE_MIGRATE, null)).isTrue();
    assertThat(callback.getCallbackName()).isEqualTo("pgvector-required");
  }

  /** Lo mismo que arma Spring Boot, con el callback registrado. */
  private static Flyway flyway(PostgreSQLContainer<?> postgres) {
    return Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm")
        .defaultSchema("llm")
        .createSchemas(true)
        .callbacks(new PgVectorRequiredCallback())
        .load();
  }

  private static PostgreSQLContainer<?> container(String image) {
    return new PostgreSQLContainer<>(
        DockerImageName.parse(image).asCompatibleSubstituteFor("postgres"));
  }
}
