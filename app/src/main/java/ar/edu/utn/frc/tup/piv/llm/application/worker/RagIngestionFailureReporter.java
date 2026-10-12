package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RagIngestionJobRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Cierra un trabajo y publica su resultado hacia Tema 02 por el outbox en
 * una sola transacción: Dead-Letter con
 * {@code MATERIAL_INDEXING_FAILED}, o SUCCEEDED con
 * {@code MATERIAL_INDEXED} (#7444). Separadas, una caída entre el UPDATE y el
 * insert dejaba el material cerrado sin que Tema 02 se enterara. La
 * transacción es corta a propósito: no envuelve la extracción ni las llamadas
 * al AI Gateway. */
@Component
public class RagIngestionFailureReporter {
  /** Cola interna de trabajos. */
  private final RagIngestionJobRepository jobs;
  /** Productor de eventos (escribe en el outbox de la misma transacción). */
  private final KafkaEventProducer eventProducer;
  /** Métricas de observabilidad RAG. */
  private final RagMetrics metrics;

  /** @param jobsParam cola interna de trabajos
   * @param eventProducerParam productor de eventos (outbox)
   * @param metricsParam métricas de observabilidad RAG */
  @Autowired
  public RagIngestionFailureReporter(
      RagIngestionJobRepository jobsParam,
      KafkaEventProducer eventProducerParam,
      RagMetrics metricsParam) {
    this.jobs = jobsParam;
    this.eventProducer = eventProducerParam;
    this.metrics = metricsParam;
  }

  /** Compatibilidad sin métricas explícitas.
   * @param jobsParam cola interna de trabajos
   * @param eventProducerParam productor de eventos (outbox) */
  public RagIngestionFailureReporter(
      RagIngestionJobRepository jobsParam, KafkaEventProducer eventProducerParam) {
    this(jobsParam, eventProducerParam, new RagMetrics());
  }

  /** Descarta un trabajo sin más reintentos y notifica el fallo a Tema 02.
   * @param job trabajo a descartar
   * @param attempts intentos consumidos, incluido este
   * @param reason causa legible, conservada solo en {@code last_error}
   * @param details código interno estable; el evento lleva su motivo del
   *     contrato ({@link MaterialIndexingFailureReason}) */
  @Transactional
  public void discardAndReport(
      RagIngestionJob job, int attempts, String reason, String details) {
    if (!jobs.markDeadLetter(job.id(), attempts, reason)) {
      // Ya no estaba RUNNING: el material se retiró mientras se procesaba y un
      // retiro no tiene resultado (#7610). Publicar acá le daría dos a Tema 02.
      return;
    }
    metrics.recordIngestionFailure(job.sourceType().name(), RagFailureReason.fromDetails(details));
    metrics.recordJobStateTransition(RagJobState.DEAD_LETTER);
    publish(job, details);
  }

  /** Cierra el trabajo como SUCCEEDED y publica {@code MATERIAL_INDEXED}
   * (#7444). Si el trabajo ya no estaba RUNNING (el material se retiró
   * mientras se indexaba) no publica nada: un retiro no tiene resultado.
   * @param job trabajo indexado
   * @param document versión indexada, o la ya existente si era un reproceso
   * @return {@code true} si cerró el trabajo y encoló el evento */
  @Transactional
  public boolean completeAndReport(RagIngestionJob job, RagDocument document) {
    if (!jobs.markSucceeded(job.id(), document.id())) {
      return false;
    }
    withJobCorrelation(
        job,
        () ->
            // Key materialId (contrato con Tema 02): ordena los resultados de un
            // mismo material, que es lo que Cursos reconcilia.
            eventProducer.enqueue(
                KafkaTopics.LLM_EVENTS,
                job.contentId(),
                RagIngestionJobWorker.MATERIAL_INDEXED,
                new RagIngestionJobWorker.MaterialIndexedPayload(
                    job.contentId(), job.version(), job.courseCohortId(),
                    document.chunkCount())));
    return true;
  }

  /** Marca un trabajo como FAILED (recuperable). Un trabajo por referencia no
   * se puede reintentar ({@code markFailed} purga la URL prefirmada y solo
   * Cursos puede republicar): su FAILED es terminal y publica
   * {@code MATERIAL_INDEXING_FAILED} (#7610). Los anteriores al contrato siguen
   * reintentables por la API y no publican nada.
   * @param job trabajo a marcar
   * @param attempts intentos consumidos
   * @param reason causa legible
   * @param details código estable de fallo */
  @Transactional
  public void reportFailed(
      RagIngestionJob job, int attempts, String reason, String details) {
    if (!jobs.markFailed(job.id(), attempts, reason)) {
      return;
    }
    metrics.recordIngestionFailure(job.sourceType().name(), RagFailureReason.fromDetails(details));
    metrics.recordJobStateTransition(RagJobState.FAILED);
    if (job.source().mediaType() != null) {
      publish(job, details);
    }
  }

  /** Recupera los RUNNING huérfanos y notifica los que agotaron sus intentos.
   * @param staleBefore instante anterior al cual un RUNNING es huérfano
   * @param maxAttempts intentos a partir de los cuales se descarta
   * @param retryDelay espera antes del siguiente intento de los reencolados
   * @param details código estable del tipo de fallo, sin URL ni excepción
   * @return los trabajos que quedaron en Dead-Letter por agotar sus intentos */
  @Transactional
  public List<RagIngestionJob> recoverAndReport(
      OffsetDateTime staleBefore, int maxAttempts, Duration retryDelay, String details) {
    List<RagIngestionJob> discarded =
        jobs.recoverStaleRunning(staleBefore, maxAttempts, retryDelay);
    for (RagIngestionJob job : discarded) {
      metrics.recordIngestionFailure(job.sourceType().name(), RagFailureReason.fromDetails(details));
      metrics.recordJobStateTransition(RagJobState.DEAD_LETTER);
      publish(job, details);
    }
    return discarded;
  }

  /** @param job trabajo fallido
   * @param details código estable del tipo de fallo, sin URL ni excepción */
  private void publish(RagIngestionJob job, String details) {
    withJobCorrelation(
        job,
        () ->
            // Key materialId, igual que MATERIAL_INDEXED (contrato con Tema 02):
            // los dos resultados de un material quedan en la misma partición.
            eventProducer.enqueue(
                KafkaTopics.LLM_EVENTS,
                job.contentId(),
                RagIngestionJobWorker.MATERIAL_INDEXING_FAILED,
                new RagIngestionJobWorker.MaterialIndexingFailedPayload(
                    job.contentId(),
                    job.version(),
                    job.courseCohortId(),
                    MaterialIndexingFailureReason.fromDetails(details))));
  }

  /** Publica con la correlación del trabajo, no la del hilo. El worker corre
   * en el scheduler, sin MDC, así que sin esto el outbox abriría una traza
   * nueva y se perdería el vínculo con el evento que originó la ingesta.
   * @param job trabajo cuyo resultado se publica
   * @param publication escritura en el outbox */
  private static void withJobCorrelation(RagIngestionJob job, Runnable publication) {
    String previousRequestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    String previousTraceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    if (job.requestId() != null) {
      MDC.put(TraceContext.REQUEST_ID_MDC_KEY, job.requestId());
    }
    if (job.traceparent() != null) {
      MDC.put(TraceContext.TRACEPARENT_MDC_KEY, job.traceparent());
    }
    try {
      publication.run();
    } finally {
      restore(TraceContext.REQUEST_ID_MDC_KEY, previousRequestId);
      restore(TraceContext.TRACEPARENT_MDC_KEY, previousTraceparent);
    }
  }

  /** @param key clave del MDC a restaurar
   * @param previous valor previo, o {@code null} si no había */
  private static void restore(String key, String previous) {
    if (previous == null) {
      MDC.remove(key);
    } else {
      MDC.put(key, previous);
    }
  }
}
