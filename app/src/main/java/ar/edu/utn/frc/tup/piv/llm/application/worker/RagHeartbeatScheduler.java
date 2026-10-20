package ar.edu.utn.frc.tup.piv.llm.application.worker;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** Late el lease de los jobs RAG en un hilo propio. No usa el scheduler global
 * de la aplicación para no serializar (ni alterar) las tareas de otros equipos
 * que comparten {@code @Scheduled}. */
@Component
@ConditionalOnProperty(
    name = "spring.task.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class RagHeartbeatScheduler implements SmartLifecycle {
  /** Diagnóstico de latidos fallidos. */
  private static final Logger LOG = LoggerFactory.getLogger(RagHeartbeatScheduler.class);

  /** Worker cuyo lease se renueva. */
  private final RagIngestionJobWorker worker;
  /** Intervalo del latido, en milisegundos. */
  private final long heartbeatMs;

  /** Ejecutor dedicado del latido, o {@code null} mientras está detenido. */
  private ScheduledExecutorService executor;
  /** Indica si el latido está activo. */
  private volatile boolean running;

  /** @param workerParam worker cuyo lease se renueva
   * @param heartbeatMsParam intervalo del latido, en milisegundos */
  public RagHeartbeatScheduler(
      RagIngestionJobWorker workerParam,
      @Value("${llm.rag.worker-heartbeat-ms:60000}") long heartbeatMsParam) {
    this.worker = workerParam;
    this.heartbeatMs = heartbeatMsParam;
  }

  /** Arranca el hilo dedicado del latido. */
  @Override
  public void start() {
    if (running) {
      return;
    }
    executor =
        Executors.newSingleThreadScheduledExecutor(
            task -> {
              Thread thread = new Thread(task, "rag-heartbeat");
              thread.setDaemon(true);
              return thread;
            });
    executor.scheduleWithFixedDelay(this::beat, heartbeatMs, heartbeatMs, TimeUnit.MILLISECONDS);
    running = true;
  }

  /** Ejecuta un latido tolerando fallos transitorios de la base. */
  private void beat() {
    try {
      worker.heartbeatRunningJobs();
    } catch (RuntimeException failure) {
      LOG.warn(
          "Latido de la ingesta RAG fallido [motivo={}]", failure.getClass().getSimpleName());
    }
  }

  /** Detiene el hilo dedicado del latido. */
  @Override
  public void stop() {
    running = false;
    if (executor != null) {
      executor.shutdownNow();
    }
  }

  /** @return si el latido está activo */
  @Override
  public boolean isRunning() {
    return running;
  }
}
