package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorSchema;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Optional;
import javax.sql.DataSource;
import org.flywaydb.core.api.Location;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.flyway.FlywayConfigurationCustomizer;
import org.springframework.stereotype.Component;

/** Elige qué variante de V28 ve Flyway: la original (con pgvector) o la que
 * omite la parte vectorial, para que el servicio migre y arranque sobre un
 * PostgreSQL sin la extensión (p. ej. el {@code postgres:16-alpine} del mesh).
 * La elección es estable: si V28 ya se aplicó, se usa la variante con la que
 * se aplicó, así su checksum siempre valida. */
@Component
public class RagMigrationLocationCustomizer implements FlywayConfigurationCustomizer {
  /** Variante original de V28, con pgvector (contenido idéntico al histórico). */
  public static final String WITH_PGVECTOR = "classpath:db/rag/pgvector";
  /** Variante de V28 sin la extensión, la columna vectorial ni el índice HNSW. */
  public static final String WITHOUT_PGVECTOR = "classpath:db/rag/sin-pgvector";
  /** Logger de la variante elegida. */
  private final Logger logger;

  /** Crea el customizer con su logger; la variante se decide en cada arranque
   * mirando la base. */
  public RagMigrationLocationCustomizer() {
    this.logger = LoggerFactory.getLogger(RagMigrationLocationCustomizer.class);
  }

  /** Agrega a las locations configuradas la carpeta de la variante de V28 que
   * corresponde a esta base.
   * @param configuration configuración de Flyway armada por Spring Boot */
  @Override
  public void customize(FluentConfiguration configuration) {
    String variant = chooseVariant(configuration);
    Location[] current = configuration.getLocations();
    Location[] locations = Arrays.copyOf(current, current.length + 1);
    locations[current.length] = new Location(variant);
    configuration.locations(locations);
  }

  private String chooseVariant(FluentConfiguration configuration) {
    DataSource dataSource = configuration.getDataSource();
    String schema =
        Optional.ofNullable(configuration.getDefaultSchema()).orElse(PgVectorSchema.SCHEMA);
    try (Connection connection = dataSource.getConnection()) {
      Optional<String> applied =
          PgVectorSchema.appliedV28Description(connection, schema, configuration.getTable());
      if (applied.isPresent()) {
        return PgVectorSchema.V28_WITHOUT_PGVECTOR_DESCRIPTION.equals(applied.get())
            ? WITHOUT_PGVECTOR
            : WITH_PGVECTOR;
      }
      if (PgVectorSchema.vectorAvailable(connection)) {
        return WITH_PGVECTOR;
      }
      logger.warn(
          "PostgreSQL sin la extensión pgvector: V28 se aplica sin la parte vectorial y RAG queda"
              + " deshabilitado hasta que la base tenga pgvector.");
      return WITHOUT_PGVECTOR;
    } catch (SQLException error) {
      throw new IllegalStateException(
          "No se pudo inspeccionar la base para elegir la variante de V28", error);
    }
  }
}
