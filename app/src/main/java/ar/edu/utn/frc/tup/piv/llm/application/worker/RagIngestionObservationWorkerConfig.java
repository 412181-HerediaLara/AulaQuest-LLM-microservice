package ar.edu.utn.frc.tup.piv.llm.application.worker;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma las ventanas de tiempo del monitor de resultados de ingesta. */
@Configuration
public class RagIngestionObservationWorkerConfig {

  /** @param lookback ventana de observación
   * @param resultGrace gracia para el resultado terminal
   * @param outboxDelay umbral del relay
   * @return ventanas agrupadas del monitor */
  @Bean
  public RagIngestionObservationWorker.Windows ragIngestionObservationWindows(
      @Value("${llm.rag.observability.observation.lookback:PT24H}") Duration lookback,
      @Value("${llm.rag.observability.observation.result-grace:PT5M}") Duration resultGrace,
      @Value("${llm.rag.observability.observation.outbox-delay:PT5M}") Duration outboxDelay) {
    return new RagIngestionObservationWorker.Windows(lookback, resultGrace, outboxDelay);
  }
}
