package ar.edu.utn.frc.tup.piv.fixtures;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Punto de entrada del simulador de datos externos del laboratorio. */
@SpringBootApplication
public final class FixturesApplication {

  private FixturesApplication() {
  }

  /**
   * Arranca el servicio.
   * @param args argumentos de línea de comandos
   */
  public static void main(String[] args) {
    SpringApplication.run(FixturesApplication.class, args);
  }
}
