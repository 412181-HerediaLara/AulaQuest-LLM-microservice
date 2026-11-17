package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.configuration.HotfixPricesV271Callback;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Producción quedó en V270 + la V271 de precios de un hotfix. El upgrade a develop (V271 del cuaderno ...
 * V278) tiene que arrancar solo, sin SQL a mano y sin duplicar precios. */
class HotfixPricesV271CallbackIT {
  private static final String PRICES_V277 = "db/migration/V277__ai_model_price_production_models.sql";
  private static final String HISTORY = "llm.flyway_schema_history";
  private static final String PRICE_ROWS = "select count(*) from llm.ai_model_price where model in"
      + " ('deepseek-v4.1-flash', 'qwen3.8-flash', 'muse-spark-1.3-contributor', 'deepseek-v4.1-flash-free',"
      + " 'qwen/qwen3.8-27b', 'gemini-3.5-flash-lite')";

  @TempDir
  Path hotfix;

  @Test
  @DisplayName("Dada la base de producción con la V271 de precios del hotfix, cuando arranca develop,"
      + " entonces quita esa fila del historial, aplica V271 a V278 en orden y no duplica precios")
  void upgradesAProductionBaseThatAppliedThePricesAsV271() throws IOException {
    try (PostgreSQLContainer<?> postgres = container()) {
      postgres.start();
      productionBase(postgres);
      JdbcTemplate jdbc = jdbc(postgres);
      int prices = jdbc.queryForObject(PRICE_ROWS, Integer.class);
      assertThat(prices).as("el hotfix cargó los precios").isPositive();

      Flyway develop = configure(postgres).callbacks(new HotfixPricesV271Callback()).load();
      develop.migrate();
      develop.validate();

      assertThat(develop.info().pending()).isEmpty();
      assertThat(develop.info().current().getVersion().getVersion()).isEqualTo(lastClasspathVersion(develop));
      assertThat(jdbc.queryForObject("select count(*) from " + HISTORY + " where script = ?", Integer.class,
          "V271__ai_model_price_production_models.sql")).as("la fila del hotfix ya no está").isZero();
      assertThat(jdbc.queryForObject("select script from " + HISTORY + " where version = '271'", String.class))
          .isEqualTo("V271__notebook_sources.sql");
      assertThat(jdbc.queryForObject("select count(*) from " + HISTORY + " where version = '277' and success",
          Integer.class)).isOne();
      assertThat(jdbc.queryForObject("select to_regclass('llm.notebook_sources') is not null", Boolean.class))
          .as("la V271 del cuaderno se aplicó").isTrue();
      assertThat(jdbc.queryForObject(PRICE_ROWS, Integer.class)).as("la V277 no duplicó precios")
          .isEqualTo(prices);
    }
  }

  @Test
  @DisplayName("Sin el callback, la misma base no arranca: la V271 aplicada no es la del classpath")
  void withoutTheCallbackTheProductionBaseDoesNotValidate() throws IOException {
    try (PostgreSQLContainer<?> postgres = container()) {
      postgres.start();
      productionBase(postgres);

      assertThatThrownBy(() -> configure(postgres).load().migrate()).isInstanceOf(FlywayException.class);
    }
  }

  @Test
  @DisplayName("En una base nueva el callback no hace nada y la cadena se aplica completa")
  void doesNothingOnAFreshBase() {
    try (PostgreSQLContainer<?> postgres = container()) {
      postgres.start();
      Flyway flyway = configure(postgres).callbacks(new HotfixPricesV271Callback()).load();
      flyway.migrate();

      assertThat(flyway.info().pending()).isEmpty();
      assertThat(jdbc(postgres).queryForObject("select count(*) from " + HISTORY + " where version = '271'",
          Integer.class)).isOne();
    }
  }

  /** develop hasta V270 y después la V271 de precios tal como la aplicó el hotfix (mismo SQL que la V277). */
  private void productionBase(PostgreSQLContainer<?> postgres) throws IOException {
    configure(postgres).target("270").load().migrate();
    try (InputStream sql = getClass().getClassLoader().getResourceAsStream(PRICES_V277)) {
      assertThat(sql).as(PRICES_V277).isNotNull();
      Files.writeString(hotfix.resolve("V271__ai_model_price_production_models.sql"),
          new String(sql.readAllBytes(), StandardCharsets.UTF_8));
    }
    Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm")
        .locations("filesystem:" + hotfix.toAbsolutePath())
        .ignoreMigrationPatterns("*:missing")
        .load().migrate();
  }

  private static String lastClasspathVersion(Flyway flyway) {
    var all = flyway.info().all();
    return all[all.length - 1].getVersion().getVersion();
  }

  private static FluentConfiguration configure(PostgreSQLContainer<?> postgres) {
    return Flyway.configure()
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .schemas("llm").defaultSchema("llm").createSchemas(true)
        .placeholders(Map.of("existing_data_organization_id", "a0000000-0000-4000-8000-000000000001"));
  }

  private static JdbcTemplate jdbc(PostgreSQLContainer<?> postgres) {
    return new JdbcTemplate(new DriverManagerDataSource(
        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
  }

  private static PostgreSQLContainer<?> container() {
    return new PostgreSQLContainer<>(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));
  }
}
