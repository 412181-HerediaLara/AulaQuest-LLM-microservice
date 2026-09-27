package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorSchema;
import ar.edu.utn.frc.tup.piv.llm.configuration.PgVectorSchemaCallback;
import ar.edu.utn.frc.tup.piv.llm.configuration.RagMigrationLocationCustomizer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * La cadena Flyway con V28 opcional en pgvector: migra completa sobre {@code postgres:16-alpine}
 * (sin la extensión), sigue idéntica sobre {@code pgvector/pgvector:pg16} y una base migrada sin
 * pgvector se completa sola cuando la extensión aparece, sin checksum roto ni {@code repair}.
 */
class OptionalPgVectorMigrationIT {

  private static final String ALPINE = "postgres:16-alpine";
  private static final String PGVECTOR = "pgvector/pgvector:pg16";
  private static final String ORIGINAL_V28 = "tutor conversations and rag";
  private static final String LAST_VERSION = "42";

  @Test
  @DisplayName(
      "Dado PostgreSQL sin pgvector, cuando arranca la migración, entonces aplica V28 sin la parte"
          + " vectorial, completa la cadena y valida")
  void migratesTheWholeChainWithoutPgvector() throws Exception {
    try (PostgreSQLContainer<?> postgres = container(ALPINE)) {
      postgres.start();

      Flyway flyway = springLikeFlyway(postgres).load();
      flyway.migrate();
      flyway.validate();

      try (Connection connection = connect(postgres)) {
        assertThat(v28Description(connection))
            .isEqualTo(PgVectorSchema.V28_WITHOUT_PGVECTOR_DESCRIPTION);
        assertThat(lastVersion(connection)).isEqualTo(LAST_VERSION);
        assertThat(PgVectorSchema.vectorAvailable(connection)).isFalse();
        assertThat(PgVectorSchema.embeddingColumnReady(connection, "llm")).isFalse();
        assertThat(tableExists(connection, "llm.conversations")).isTrue();
        assertThat(tableExists(connection, "llm.rag_chunks")).isTrue();
      }
    }
  }

  @Test
  @DisplayName(
      "Dado PostgreSQL con pgvector, cuando arranca la migración, entonces aplica la V28 original y"
          + " RAG queda con columna vectorial e índice HNSW")
  void keepsTheOriginalV28WithPgvector() throws Exception {
    try (PostgreSQLContainer<?> postgres = container(PGVECTOR)) {
      postgres.start();

      Flyway flyway = springLikeFlyway(postgres).load();
      flyway.migrate();
      // Segundo arranque: la variante elegida no cambia y el checksum valida.
      Flyway again = springLikeFlyway(postgres).load();
      again.migrate();
      again.validate();

      try (Connection connection = connect(postgres)) {
        assertThat(v28Description(connection)).isEqualTo(ORIGINAL_V28);
        assertThat(PgVectorSchema.embeddingColumnReady(connection, "llm")).isTrue();
        assertThat(hnswIndexExists(connection)).isTrue();
      }
    }
  }

  @Test
  @DisplayName(
      "Dada una base migrada sin pgvector, cuando la extensión pasa a estar disponible y el"
          + " servicio reinicia, entonces valida sin repair y agrega la columna y el índice")
  void completesTheVectorSchemaWhenPgvectorBecomesAvailable() throws Exception {
    try (PostgreSQLContainer<?> postgres = container(PGVECTOR)) {
      postgres.start();
      // Estado del mesh: V28 aplicada en su variante sin pgvector (base sin la extensión).
      Flyway.configure()
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm")
          .defaultSchema("llm")
          .createSchemas(true)
          .locations("classpath:db/migration", RagMigrationLocationCustomizer.WITHOUT_PGVECTOR)
          .load()
          .migrate();
      try (Connection connection = connect(postgres)) {
        assertThat(PgVectorSchema.embeddingColumnReady(connection, "llm")).isFalse();
      }

      Flyway restarted = springLikeFlyway(postgres).load();
      restarted.validate();
      restarted.migrate();

      try (Connection connection = connect(postgres)) {
        assertThat(v28Description(connection))
            .isEqualTo(PgVectorSchema.V28_WITHOUT_PGVECTOR_DESCRIPTION);
        assertThat(PgVectorSchema.embeddingColumnReady(connection, "llm")).isTrue();
        assertThat(hnswIndexExists(connection)).isTrue();
      }
    }
  }

  @Test
  @DisplayName(
      "Dado llm.rag.enabled=false, cuando termina la migración, entonces el callback no toca el"
          + " esquema vectorial")
  void callbackIsInactiveWhenRagIsDisabled() throws Exception {
    try (PostgreSQLContainer<?> postgres = container(PGVECTOR)) {
      postgres.start();
      Flyway.configure()
          .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
          .schemas("llm")
          .defaultSchema("llm")
          .createSchemas(true)
          .locations("classpath:db/migration", RagMigrationLocationCustomizer.WITHOUT_PGVECTOR)
          .callbacks(new PgVectorSchemaCallback("false"))
          .load()
          .migrate();

      try (Connection connection = connect(postgres)) {
        assertThat(PgVectorSchema.embeddingColumnReady(connection, "llm")).isFalse();
      }
    }
  }

  /** Lo mismo que arma Spring Boot: locations por defecto + customizer + callback en modo auto. */
  private static FluentConfiguration springLikeFlyway(PostgreSQLContainer<?> postgres) {
    FluentConfiguration configuration =
        Flyway.configure()
            .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
            .schemas("llm")
            .defaultSchema("llm")
            .createSchemas(true)
            .callbacks(new PgVectorSchemaCallback("auto"));
    new RagMigrationLocationCustomizer().customize(configuration);
    return configuration;
  }

  private static PostgreSQLContainer<?> container(String image) {
    return new PostgreSQLContainer<>(
        DockerImageName.parse(image).asCompatibleSubstituteFor("postgres"));
  }

  private static Connection connect(PostgreSQLContainer<?> postgres) throws Exception {
    return DriverManager.getConnection(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
  }

  private static String v28Description(Connection connection) throws Exception {
    return single(
        connection, "select description from llm.flyway_schema_history where version = '28'");
  }

  private static String lastVersion(Connection connection) throws Exception {
    return single(
        connection,
        "select version from llm.flyway_schema_history where version is not null and success"
            + " order by installed_rank desc limit 1");
  }

  private static boolean hnswIndexExists(Connection connection) throws Exception {
    return single(
            connection,
            "select count(*) from pg_indexes where schemaname = 'llm' and indexname ="
                + " 'rag_chunks_hnsw_idx' and indexdef like '%hnsw%'")
        .equals("1");
  }

  private static boolean tableExists(Connection connection, String table) throws Exception {
    return single(connection, "select to_regclass('" + table + "')") != null;
  }

  private static String single(Connection connection, String sql) throws Exception {
    try (Statement statement = connection.createStatement();
        ResultSet rs = statement.executeQuery(sql)) {
      rs.next();
      return rs.getString(1);
    }
  }
}
