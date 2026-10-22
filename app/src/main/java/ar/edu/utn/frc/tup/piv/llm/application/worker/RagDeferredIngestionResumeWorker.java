package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionWorkerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Reanuda trabajos de ingesta diferidos por modo sin IA (FR-022).
 * Consulta periódicamente cohortes con trabajos en {@code DEFERRED_NO_AI} y, si
 * la cohorte ahora cuenta con IA habilitada, vuelve sus trabajos a la cola
 * {@code QUEUED}. Sin transacción envolvente: el modo se consulta por HTTP y
 * cada reanudación es un {@code UPDATE} atómico propio. */
@Component
public class RagDeferredIngestionResumeWorker {

  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(RagDeferredIngestionResumeWorker.class);

  /** Cantidad por defecto de cohortes con trabajos diferidos a inspeccionar. */
  private static final int DEFAULT_BATCH_SIZE = 50;

  /** Cola interna de trabajos. */
  private final RagIngestionWorkerQueuePort jobs;

  /** Guarda de acceso a modelos por cohorte. */
  private final CourseAiGuard guard;

  /** Cantidad máxima de cohortes a inspeccionar por ciclo. */
  private final int batchSize;

  /** Última cohorte revisada; {@code null} vuelve a empezar desde la primera.
   * Vive en memoria: con varias réplicas cada una recorre por su cuenta, y
   * reanudar es idempotente. */
  private final AtomicReference<UUID> cursor = new AtomicReference<>();

  /** Constructor con tamaño de lote por defecto.
   * @param jobsParam cola interna de trabajos
   * @param guardParam guarda de acceso a modelos por cohorte */
  public RagDeferredIngestionResumeWorker(
      RagIngestionWorkerQueuePort jobsParam,
      CourseAiGuard guardParam) {
    this(jobsParam, guardParam, DEFAULT_BATCH_SIZE);
  }

  /** Constructor principal inyectable.
   * @param jobsParam cola interna de trabajos
   * @param guardParam guarda de acceso a modelos por cohorte
   * @param batchSizeParam cantidad máxima de cohortes a inspeccionar por ciclo */
  @Autowired
  public RagDeferredIngestionResumeWorker(
      RagIngestionWorkerQueuePort jobsParam,
      CourseAiGuard guardParam,
      @Value("${llm.rag.deferred-resume.batch-size:50}") int batchSizeParam) {
    this.jobs = jobsParam;
    this.guard = guardParam;
    this.batchSize = batchSizeParam;
  }

  /** Revisa la página siguiente de cohortes con trabajos diferidos y reanuda las
   * que tienen IA habilitada; al llegar al final vuelve a empezar.
   * @return cantidad total de trabajos reanudados */
  @Scheduled(fixedDelayString = "${llm.rag.deferred-resume-delay-ms:60000}")
  public int resumeDeferred() {
    List<UUID> cohorts = jobs.findCohortsWithDeferredAfter(cursor.get(), batchSize);
    cursor.set(cohorts.size() < batchSize ? null : cohorts.get(cohorts.size() - 1));
    int totalResumed = 0;
    for (UUID cohortId : cohorts) {
      if (guard != null && guard.allowsRag(cohortId)) {
        int resumed = jobs.resumeDeferred(cohortId);
        totalResumed += resumed;
        LOG.info("Reanudada ingesta diferida [cohorte={}, trabajos={}]", cohortId, resumed);
      }
    }
    return totalResumed;
  }
}
