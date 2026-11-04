package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialIngestionQueuePort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Punto de entrada de la ingesta asíncrona de materiales del curso (HU 4477):
 * encola el trabajo y permite consultar su estado; el worker lo procesa. */
@Service
public class RagMaterialIngestionService {

  /** Cola interna de trabajos de ingesta. */
  private final RagMaterialIngestionQueuePort jobs;

  /** Métricas de observabilidad RAG (#4009). */
  private final RagMetrics metrics;

  /** Descarga el material al encolarlo, mientras la URL sigue vigente. */
  private final RagMaterialPrefetcher prefetcher;

  /** @param jobsParam cola interna de trabajos
   * @param metricsParam métricas de observabilidad RAG
   * @param prefetcherParam descarga del material al encolarlo */
  public RagMaterialIngestionService(
      RagMaterialIngestionQueuePort jobsParam,
      RagMetrics metricsParam,
      RagMaterialPrefetcher prefetcherParam) {
    this.jobs = jobsParam;
    this.metrics = metricsParam;
    this.prefetcher = prefetcherParam;
  }

  /** @param courseCohortId cohorte propietaria
   * @param source material a procesar (incluye su trazabilidad)
   * @return el trabajo encolado, o vacío si ese material ya tenía uno pendiente */
  public Optional<RagIngestionJob> enqueue(UUID courseCohortId, RagIngestionJob.Source source) {
    Optional<RagIngestionJob> enqueued = jobs.enqueue(courseCohortId, source);
    enqueued.ifPresent(job -> {
      metrics.recordJobStateTransition(
          RagMaterialMetricContext.from(job).orElse(null), RagJobState.QUEUED);
      prefetcher.prefetchAfterCommit(job);
    });
    return enqueued;
  }

  /** Encola un material con contenido inline de sección (SDD 10).
   * @param courseCohortId cohorte propietaria
   * @param source material a procesar (incluye su trazabilidad)
   * @param section contenido de la sección
   * @return el trabajo encolado, o vacío si ese material ya tenía uno pendiente */
  public Optional<RagIngestionJob> enqueue(
      UUID courseCohortId,
      RagIngestionJob.Source source,
      ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent section) {
    if (section == null) {
      return enqueue(courseCohortId, source);
    }
    Optional<RagIngestionJob> enqueued = jobs.enqueue(courseCohortId, source, section);
    enqueued.ifPresent(job -> {
      metrics.recordJobStateTransition(
          RagMaterialMetricContext.from(job).orElse(null), RagJobState.QUEUED);
      prefetcher.prefetchAfterCommit(job);
    });
    return enqueued;
  }

  /** @param jobId trabajo a consultar
   * @return el trabajo, si existe */
  public Optional<RagIngestionJob> find(UUID jobId) {
    return jobs.findById(jobId);
  }

  /** Registra un evento de {@code courses.events} mandado a dead-letter, por
   * motivo cerrado (EP-09, T01 e IMP-05). Cubre tanto la validación del envelope
   * como el resto de los descartes del listener (payload inválido, origen
   * deshabilitado, no procesable), para que ninguno quede en silencio.
   * @param reason motivo cerrado del rechazo (p. ej. {@code traceparent}) */
  public void recordEventRejection(String reason) {
    metrics.recordEventRejected(reason);
  }
}
