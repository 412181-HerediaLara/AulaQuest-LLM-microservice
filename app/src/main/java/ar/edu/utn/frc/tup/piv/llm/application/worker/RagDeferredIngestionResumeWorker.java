package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionWorkerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Reanuda trabajos de ingesta diferidos por modo sin IA (FR-022).
 * Consulta periódicamente cohortes con trabajos en {@code DEFERRED_NO_AI}
 * mediante bloqueo pesimista y, si la cohorte ahora cuenta con IA habilitada,
 * vuelve los trabajos a la cola {@code QUEUED} para que sean indexados. */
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

  /** Busca cohortes con trabajos diferidos y las reanuda si tienen IA habilitada.
   * @return cantidad total de trabajos reanudados */
  @Scheduled(fixedDelayString = "${llm.rag.deferred-resume-delay-ms:60000}")
  @Transactional
  public int resumeDeferred() {
    List<UUID> cohorts = jobs.findCohortsWithDeferred(batchSize);
    int totalResumed = 0;
    for (UUID cohortId : cohorts) {
      if (guard != null && guard.allows(cohortId)) {
        int resumed = jobs.resumeDeferred(cohortId);
        totalResumed += resumed;
        LOG.info("Reanudada ingesta diferida [cohorte={}, trabajos={}]", cohortId, resumed);
      }
    }
    return totalResumed;
  }
}
