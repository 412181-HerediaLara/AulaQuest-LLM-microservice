package ar.edu.utn.frc.tup.piv.llm.configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Ejecutor de la indexación de manuales de ayuda. */
@Configuration
public class HelpIndexingConfiguration {

  /**
   * Un solo hilo: las indexaciones corren de a una y no compiten
   * por el proveedor de embeddings.
   *
   * @return ejecutor de la indexación en segundo plano
   */
  @Bean(name = "helpIndexingExecutor", destroyMethod = "shutdown")
  public ExecutorService helpIndexingExecutor() {
    return Executors.newSingleThreadExecutor(runnable -> {
      Thread thread = new Thread(runnable, "help-indexing");
      thread.setDaemon(true);
      return thread;
    });
  }
}
