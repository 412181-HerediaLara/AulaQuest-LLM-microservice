package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Escribe el registro de llamadas de IA sin demorar la llamada.
 * Por defecto usa un hilo propio y una cola acotada: si la base se degrada,
 * la llamada de IA no espera y, con la cola llena, se descarta la fila. */
@Component
public class AiCallLogWriter {
  /** Logger de fallos; nunca incluye pedidos ni respuestas. */
  private static final Logger LOG =
      LoggerFactory.getLogger(AiCallLogWriter.class);
  /** Segundos que se espera, al apagar, a que se vacíe la cola. */
  private static final long SHUTDOWN_WAIT_SECONDS = 5;
  /** Registro persistente de llamadas. */
  private final AiCallLogPort port;
  /** Hilo de escritura, o {@code null} si se escribe en el mismo hilo. */
  private final ThreadPoolExecutor executor;

  /** @param portParam registro persistente de llamadas
   * @param async si se escribe en un hilo propio
   * @param queueCapacity filas que pueden esperar antes de descartar */
  @Autowired
  public AiCallLogWriter(
      AiCallLogPort portParam,
      @Value("${llm.consumption.async-persist:true}") boolean async,
      @Value("${llm.consumption.queue-capacity:1000}") int queueCapacity) {
    this(portParam, async ? newExecutor(queueCapacity) : null);
  }

  private AiCallLogWriter(
      AiCallLogPort portParam, ThreadPoolExecutor executorParam) {
    this.port = portParam;
    this.executor = executorParam;
  }

  /** @param port registro persistente de llamadas
   * @return un escritor que guarda en el mismo hilo de quien llama */
  public static AiCallLogWriter synchronous(AiCallLogPort port) {
    return new AiCallLogWriter(port, null);
  }

  /** Guarda la llamada; nunca lanza ni espera a la base si es asíncrono.
   * @param entry llamada terminada, sin pedido ni respuesta */
  public void write(AiCallEntry entry) {
    if (executor == null) {
      save(entry);
      return;
    }
    try {
      executor.execute(() -> save(entry));
    } catch (RejectedExecutionException exception) {
      LOG.warn("Cola del registro de llamadas llena: se descarta una fila");
    }
  }

  /** Guarda una llamada lógica de calibración; mismo manejo de fallos que
   * {@link #write}.
   * @param entry llamada de calibración, sin pedido ni respuesta */
  public void writeCalibration(CalibrationCallEntry entry) {
    if (executor == null) {
      saveCalibration(entry);
      return;
    }
    try {
      executor.execute(() -> saveCalibration(entry));
    } catch (RejectedExecutionException exception) {
      LOG.warn("Cola del registro de llamadas llena: se descarta una fila de calibración");
    }
  }

  /** Espera un momento a que se vacíe la cola al apagar el servicio. */
  @PreDestroy
  public void close() {
    if (executor == null) {
      return;
    }
    executor.shutdown();
    try {
      executor.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }

  private void save(AiCallEntry entry) {
    try {
      port.save(entry);
    } catch (RuntimeException exception) {
      LOG.warn(
          "No se pudo persistir la llamada de IA function={} outcome={}",
          entry.call().function(),
          entry.measure().outcome(),
          exception);
    }
  }

  private void saveCalibration(CalibrationCallEntry entry) {
    try {
      port.saveCalibration(entry);
    } catch (RuntimeException exception) {
      LOG.warn("No se pudo persistir la llamada de calibración outcome={}",
          entry.measure().outcome(), exception);
    }
  }

  private static ThreadPoolExecutor newExecutor(int queueCapacity) {
    return new ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(Math.max(1, queueCapacity)),
        runnable -> {
          Thread thread = new Thread(runnable, "ai-call-log-writer");
          thread.setDaemon(true);
          return thread;
        },
        new ThreadPoolExecutor.AbortPolicy());
  }
}
