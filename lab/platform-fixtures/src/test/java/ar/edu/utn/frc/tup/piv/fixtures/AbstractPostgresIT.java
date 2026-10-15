package ar.edu.utn.frc.tup.piv.fixtures;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Base de pruebas de integración con PostgreSQL 16 real vía Testcontainers.
 * El contenedor es único por JVM; Flyway aplica el esquema y el seed al arrancar.
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class AbstractPostgresIT {

  /** Contenedor PostgreSQL compartido por las pruebas de integración. */
  @ServiceConnection
  public static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

  static {
    POSTGRES.start();
  }
}
