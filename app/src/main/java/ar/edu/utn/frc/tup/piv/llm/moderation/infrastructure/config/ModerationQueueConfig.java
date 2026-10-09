package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationWorker.Classifiers;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationWorker.QueueSettings;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationRemoderationWorker.Storage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationDecisionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionOperations;

/** Opciones de la cola de re-moderación (EP-08, H06-02) desde
 * llm.moderation.queue.*; agrupadas para que el worker tenga como máximo 6
 * parámetros. */
@Configuration
public class ModerationQueueConfig {

  /** @param batchSize trabajos por pasada
   * @param maxAttempts intentos antes de FAILED
   * @param retryDelayMs primera espera entre intentos, en ms
   * @param maxRetryDelayMs tope de la espera, en ms
   * @return opciones de la cola */
  @Bean
  public QueueSettings moderationQueueSettings(
      @Value("${llm.moderation.queue.batch-size:10}") int batchSize,
      @Value("${llm.moderation.queue.max-attempts:5}") int maxAttempts,
      @Value("${llm.moderation.queue.retry-delay-ms:5000}") long retryDelayMs,
      @Value("${llm.moderation.queue.max-retry-delay-ms:300000}") long maxRetryDelayMs) {
    return new QueueSettings(batchSize, maxAttempts, retryDelayMs, maxRetryDelayMs);
  }

  /** @param router router de los reintentos de la cola (más tiempo por proveedor)
   * @param severity clasificador de severidad
   * @return clasificadores que usa el worker de la cola */
  @Bean
  public Classifiers moderationWorkerClassifiers(
      @Qualifier("moderationWorkerRouter") RoundRobinModerationRouter router,
      SeverityClassifier severity) {
    return new Classifiers(router, severity);
  }

  /** @param queue cola de re-moderación
   * @param decisions decisiones append-only
   * @param transactions transacción de Spring (decisión, outbox y DONE)
   * @return cola, decisiones y transacción del worker */
  @Bean
  public Storage moderationWorkerStorage(
      ModerationRemoderationQueuePort queue,
      ModerationDecisionRepositoryPort decisions,
      TransactionOperations transactions) {
    return new Storage(queue, decisions, transactions);
  }
}
