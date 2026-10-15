package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DownloadedObject;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialStagingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ObjectDownloadPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

  /** Descarga por URL prefirmada. */
  private final ObjectDownloadPort objectDownload;

  /** Copia temporal hasta indexar. */
  private final MaterialStagingPort staging;

  /** @param objectDownloadParam descarga por URL prefirmada
   * @param stagingParam copia temporal hasta indexar */
  public RagMaterialPrefetcher(
      ObjectDownloadPort objectDownloadParam, MaterialStagingPort stagingParam) {
    this.objectDownload = objectDownloadParam;
    this.staging = stagingParam;
  }

  /** Programa la descarga para después del commit del encolado: así no ocupa la
   * transacción del consumidor ni deja copias de un encolado revertido. Sin
   * transacción activa, descarga en el momento.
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
              prefetch(job);
            }
          });
    } else {
      prefetch(job);
    }
  }

  /** @param job trabajo FILE por referencia con URL vigente */
  void prefetch(RagIngestionJob job) {
    try {
      DownloadedObject downloaded =
          objectDownload.download(job.url(), job.traceparent(), job.requestId());
      staging.put(MaterialStagingPort.key(job.contentId(), job.version()), downloaded.bytes());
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

  /** @param job trabajo encolado
   * @return {@code true} si es un FILE por referencia (con tipo declarado y URL) */
  private static boolean isPrefetchable(RagIngestionJob job) {
    return job.sourceType() == SourceType.FILE
        && job.source().mediaType() != null
        && job.url() != null
        && !job.url().isBlank();
  }
}
