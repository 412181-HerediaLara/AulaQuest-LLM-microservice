package ar.edu.utn.frc.tup.piv.llm.configuration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Configura los jobs periódicos del servicio.
 * Habilitados por defecto en producción. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(
    prefix = "llm.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfiguration {
  /** Keeps Kafka acknowledgement waits off the scheduler used by other jobs.
   * @return single-thread scheduler for the outbox poll */
  @Bean(defaultCandidate = false)
  @ConditionalOnProperty(prefix = "llm.kafka", name = "enabled", havingValue = "true")
  ThreadPoolTaskScheduler outboxTaskScheduler() {
    var scheduler = new ThreadPoolTaskScheduler();
    scheduler.setThreadNamePrefix("outbox-poll-");
    return scheduler;
  }
}
