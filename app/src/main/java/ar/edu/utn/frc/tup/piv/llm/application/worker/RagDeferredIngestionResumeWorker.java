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
  /** Ventana por defecto de la copia de staging, en horas (misma config que el
   * purge de staging). */
  private static final int DEFAULT_MAX_AGE_HOURS = 24;

  /** Cola interna de trabajos. */
  private final RagIngestionWorkerQueuePort jobs;

  /** Guarda de acceso a modelos por cohorte. */
  private final CourseAiGuard guard;

  /** Cantidad máxima de cohortes a inspeccionar por ciclo. */
  private final int batchSize;

  /** Ventana de staging: no se reanudan trabajos más viejos, porque su copia y
   * su URL prefirmada ya vencieron. */
  private final int maxAgeHours;

  /** Tamaño mínimo de lote que mantiene el avance del cursor. */
  private static final int MIN_BATCH_SIZE = 1;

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
    this(jobsParam, guardParam, DEFAULT_BATCH_SIZE, DEFAULT_MAX_AGE_HOURS);
  }

  /** Constructor compatible con tamaño de lote explícito.
   * @param jobsParam cola interna de trabajos
   * @param guardParam guarda de acceso a modelos por cohorte
   * @param batchSizeParam cantidad máxima de cohortes a inspeccionar por ciclo */
  public RagDeferredIngestionResumeWorker(
      RagIngestionWorkerQueuePort jobsParam,
      CourseAiGuard guardParam,
      int batchSizeParam) {
    this(jobsParam, guardParam, batchSizeParam, DEFAULT_MAX_AGE_HOURS);
  }

  /** Constructor principal inyectable.
   * @param jobsParam cola interna de trabajos
   * @param guardParam guarda de acceso a modelos por cohorte
   * @param batchSizeParam cantidad máxima de cohortes a inspeccionar por ciclo
   * @param maxAgeHoursParam ventana de staging en horas */
  @Autowired
  public RagDeferredIngestionResumeWorker(
      RagIngestionWorkerQueuePort jobsParam,
      CourseAiGuard guardParam,
      @Value("${llm.rag.deferred-resume.batch-size:50}") int batchSizeParam,
      @Value("${llm.rag.staging.max-age-hours:24}") int maxAgeHoursParam) {
    this.jobs = jobsParam;
    this.guard = guardParam;
    // Un lote de 0 (o negativo) dejaría la página siempre vacía y el avance del
    // cursor no tiene última cohorte que recordar. El mínimo útil es 1.
    this.batchSize = Math.max(MIN_BATCH_SIZE, batchSizeParam);
    if (batchSizeParam < MIN_BATCH_SIZE) {
      LOG.warn(
          "Ingesta RAG: llm.rag.deferred-resume.batch-size={} no es válido; se usa 1",
          batchSizeParam);
    }
    this.maxAgeHours = maxAgeHoursParam;
  }

  /** Revisa la página siguiente de cohortes con trabajos diferidos, expira los
   * que quedaron fuera de la ventana de staging y reanuda los que pueden
   * vectorizar; al llegar al final vuelve a empezar.
   * @return cantidad total de trabajos reanudados */
  @Scheduled(fixedDelayString = "${llm.rag.deferred-resume-delay-ms:60000}")
  public int resumeDeferred() {
    List<UUID> cohorts = jobs.findCohortsWithDeferredAfter(cursor.get(), batchSize);
    cursor.set(
        cohorts.isEmpty() || cohorts.size() < batchSize
            ? null
            : cohorts.get(cohorts.size() - 1));
    int totalResumed = 0;
    for (UUID cohortId : cohorts) {
      int expired = jobs.expireDeferred(cohortId, maxAgeHours);
      if (expired > 0) {
        LOG.warn(
            "Ingesta RAG: diferidos fuera de la ventana de staging, descartados"
                + " [cohorte={}, trabajos={}]",
            cohortId,
            expired);
      }
      if (guard != null && guard.allowsRag(cohortId)) {
        int resumed = jobs.resumeDeferred(cohortId, maxAgeHours);
        totalResumed += resumed;
        LOG.info("Reanudada ingesta diferida [cohorte={}, trabajos={}]", cohortId, resumed);
      }
    }
    return totalResumed;
  }
}
