package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionJobQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Descarga el material apenas se encola, mientras la URL prefirmada de Cursos
 * sigue vigente (30 minutos), y deja una copia en el staging para el worker.
 * Es una optimización: si falla, el worker descarga por la URL como antes y
 * reporta el error con su código del contrato. */
@Service
public class RagMaterialPrefetcher {

  /** Diagnóstico del prefetch; nunca registra la URL prefirmada (es un secreto). */
  private static final Logger LOG = LoggerFactory.getLogger(RagMaterialPrefetcher.class);

  /** Descargas simultáneas: pocas, para no competir con el worker por la red. */
  private static final int THREADS = 2;

  /** Descargas en espera; con la cola llena se descarta y descarga el worker. */
  private static final int QUEUE_CAPACITY = 16;

  /** Descarga por URL prefirmada. */
  private final ObjectDownloadPort objectDownload;

  /** Copia temporal hasta indexar. */
  private final MaterialStagingPort staging;

  /** Estado actual del trabajo, para no dejar copias de uno ya cerrado. */
  private final RagIngestionJobQueryPort jobs;

  /** Hilos de descarga, fuera del hilo del consumidor Kafka. */
  private final Executor executor;

  /** @param objectDownloadParam descarga por URL prefirmada
   * @param stagingParam copia temporal hasta indexar
   * @param jobsParam estado actual de los trabajos */
  @Autowired
  public RagMaterialPrefetcher(
      ObjectDownloadPort objectDownloadParam,
      MaterialStagingPort stagingParam,
      RagIngestionJobQueryPort jobsParam) {
    this(objectDownloadParam, stagingParam, jobsParam, newBoundedExecutor());
  }

  /** @param objectDownloadParam descarga por URL prefirmada
   * @param stagingParam copia temporal hasta indexar
   * @param jobsParam estado actual de los trabajos
   * @param executorParam hilos de descarga */
  RagMaterialPrefetcher(
      ObjectDownloadPort objectDownloadParam,
      MaterialStagingPort stagingParam,
      RagIngestionJobQueryPort jobsParam,
      Executor executorParam) {
    this.objectDownload = objectDownloadParam;
    this.staging = stagingParam;
    this.jobs = jobsParam;
    this.executor = executorParam;
  }

  /** Programa la descarga para después del commit del encolado y la deja en
   * otro hilo: el consumidor Kafka sigue leyendo sin esperarla. Sin
   * transacción activa, la programa en el momento.
   * @param job trabajo recién encolado */
  public void prefetchAfterCommit(RagIngestionJob job) {
    if (!isPrefetchable(job)) {
      return;
    }
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              schedule(job);
            }
          });
    } else {
      schedule(job);
    }
  }

  private void schedule(RagIngestionJob job) {
    executor.execute(() -> prefetch(job));
  }

  /** @param job trabajo FILE por referencia con URL vigente */
  void prefetch(RagIngestionJob job) {
    try {
      if (!isQueued(job) || !staging.accepts(declaredSize(job))) {
        // Ya lo tomó el worker, o no habría dónde guardar la copia: descargar
        // ahora solo duplicaría la descarga que igual hace el worker.
        return;
      }
      DownloadedObject downloaded =
          objectDownload.download(job.url(), job.traceparent(), job.requestId());
      String key = MaterialStagingPort.key(job.contentId(), job.version());
      staging.put(key, downloaded.bytes());
      if (isClosed(job)) {
        // El worker terminó mientras se descargaba: la copia ya no se usa.
        staging.delete(key);
        return;
      }
      LOG.info(
          "Material descargado al recibirlo [materialId={}, version={}, bytes={}]",
          job.contentId(),
          job.version(),
          downloaded.bytes().length);
    } catch (RuntimeException failure) {
      LOG.warn(
          "No se pudo adelantar la descarga; la hace el worker [materialId={}, version={}, error={}]",
          job.contentId(),
          job.version(),
          failure.getClass().getSimpleName());
    }
  }

  private static long declaredSize(RagIngestionJob job) {
    Long size = job.source().sizeBytes();
    return size == null ? 0L : size;
  }

  private boolean isQueued(RagIngestionJob job) {
    return jobs.findById(job.id()).map(RagIngestionJob::state)
        .filter(state -> state == RagJobState.QUEUED)
        .isPresent();
  }

  private boolean isClosed(RagIngestionJob job) {
    return jobs.findById(job.id()).map(RagIngestionJob::state)
        .map(state -> state != RagJobState.QUEUED && state != RagJobState.RUNNING)
        .orElse(true);
  }

  /** @param job trabajo encolado
   * @return {@code true} si es un FILE por referencia (con tipo declarado y URL) */
  private static boolean isPrefetchable(RagIngestionJob job) {
    return job.sourceType() == SourceType.FILE
        && job.source().mediaType() != null
        && job.url() != null
        && !job.url().isBlank();
  }

  private static Executor newBoundedExecutor() {
    return new ThreadPoolExecutor(
        THREADS,
        THREADS,
        0L,
        TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(QUEUE_CAPACITY),
        runnable -> {
          Thread thread = new Thread(runnable, "rag-prefetch");
          thread.setDaemon(true);
          return thread;
        },
        (rejected, pool) ->
            LOG.warn("Cola de descargas anticipadas llena; el material lo descarga el worker"));
  }
}
