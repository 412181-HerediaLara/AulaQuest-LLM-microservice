package ar.edu.utn.frc.tup.piv.llm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Punto de entrada del microservicio `llm-service`. */
@SpringBootApplication
@EnableScheduling
public class LlmServiceApplication {
  /** @param args argumentos de línea de comandos, delegados a Spring Boot */
  public static void main(String[] args) {
    SpringApplication.run(LlmServiceApplication.class, args);
  }
}
