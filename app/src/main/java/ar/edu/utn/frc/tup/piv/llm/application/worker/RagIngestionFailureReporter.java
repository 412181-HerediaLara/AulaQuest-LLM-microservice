package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionFailurePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionFailurePort.RecoveredJobs;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionWorkerQueuePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialMetricContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialFailureDiagnostic;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialIndexingFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexedPayload;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexingFailedPayload;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagCommittedObservation;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// Separadas, una caída entre el UPDATE y el insert dejaba el material cerrado
// sin que Tema 02 se enterara. La transacción es corta a propósito: no envuelve
// la extracción ni las llamadas al AI Gateway.
/** Cierra un trabajo y publica su resultado a Tema 02 por el outbox en una
 * sola transacción: {@code MATERIAL_INDEXING_FAILED} o
 * {@code MATERIAL_INDEXED} (#7444). */
@Component
public class RagIngestionFailureReporter {
  /** Cola interna de trabajos. */
  private final RagIngestionFailurePort jobs;
  /** Productor de eventos (escribe en el outbox de la misma transacción). */
  private final KafkaEventProducer eventProducer;
  /** Métricas de observabilidad RAG. */
  private final RagMetrics metrics;
  /** Operaciones de la cola interna para consultar marcas y diferir. */
  private final RagIngestionWorkerQueuePort queue;

  /** @param jobsParam cola interna de trabajos
   * @param eventProducerParam productor de eventos (outbox)
   * @param metricsParam métricas de observabilidad RAG */
  public RagIngestionFailureReporter(
      RagIngestionFailurePort jobsParam,
      KafkaEventProducer eventProducerParam,
      RagMetrics metricsParam) {
    this.jobs = jobsParam;
    this.eventProducer = eventProducerParam;
    this.metrics = metricsParam;
    this.queue = null;
  }

  /** Constructor principal con acceso a la cola del worker para marcas de IA.
   * @param jobsParam cola interna de cierre y recuperación
   * @param eventProducerParam productor de eventos (outbox)
   * @param metricsParam métricas de observabilidad RAG
   * @param queueParam cola de operaciones del worker */
  @Autowired
  public RagIngestionFailureReporter(
      RagIngestionFailurePort jobsParam,
      KafkaEventProducer eventProducerParam,
      RagMetrics metricsParam,
      RagIngestionWorkerQueuePort queueParam) {
    this.jobs = jobsParam;
    this.eventProducer = eventProducerParam;
    this.metrics = metricsParam;
    this.queue = queueParam;
  }

  /** Compatibilidad sin métricas explícitas.
   * @param jobsParam cola interna de trabajos
   * @param eventProducerParam productor de eventos (outbox) */
  public RagIngestionFailureReporter(
      RagIngestionFailurePort jobsParam, KafkaEventProducer eventProducerParam) {
    this(jobsParam, eventProducerParam, new RagMetrics());
  }

  /** Marca el trabajo como diferido por ausencia de IA y publica MATERIAL_INDEXED
   * con chunk_count=0 si reporta a Cursos.
   * @param job trabajo a diferir
   * @return {@code true} si se marcó DEFERRED_NO_AI */
  @Transactional
  public boolean deferAndReport(RagIngestionJob job) {
    if (queue == null || !queue.lockClaim(job) || !queue.deferNoAi(job.id())) {
      return false;
    }
    RagMaterialMetricContext context = RagMaterialMetricContext.from(job).orElse(null);
    RagCommittedObservation.record(() -> metrics.recordJobStateTransition(context, RagJobState.DEFERRED_NO_AI));
    if (!reportsResultToCourses(job)) {
      return true;
    }
    boolean queued =
        withJobCorrelation(
            job,
            () ->
                eventProducer.enqueueResultForCourse(
                    KafkaTopics.LLM_EVENTS,
                    job.contentId(),
                    RagIngestionJobWorker.MATERIAL_INDEXED,
                    new MaterialIndexedPayload(
                        job.contentId(), job.version(), job.courseCohortId(), 0),
                    job.courseCohortId()));
    if (queued) {
      RagCommittedObservation.record(() -> metrics.recordMaterialResult("indexed", null));
    }
    return true;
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
    discardAndReport(job, attempts, reason, details,
        RagJobFailureClassifier.diagnosticFromDetails(details, null));
  }

  /** @param job trabajo reclamado
   * @param attempts intentos consumidos
   * @param reason codigo de error
   * @param details codigo para metricas
   * @param diagnostic diagnostico para el evento */
  @Transactional
  public void discardAndReport(
      RagIngestionJob job, int attempts, String reason, String details,
      MaterialFailureDiagnostic diagnostic) {
    if (!owns(job) || !jobs.markDeadLetter(job.id(), attempts, reason)) {
      // Ya no estaba RUNNING: el material se retiró mientras se procesaba y un
      // retiro no tiene resultado (#7610). Publicar acá le daría dos a Tema 02.
      return;
    }
    RagMaterialMetricContext context = RagMaterialMetricContext.from(job).orElse(null);
    RagCommittedObservation.record(() -> metrics.recordIngestionFailure(
        context, job.sourceType().name(), RagFailureReason.fromDetails(details)));
    RagCommittedObservation.record(() -> metrics.recordJobStateTransition(context, RagJobState.DEAD_LETTER));
    publish(job, diagnostic);
  }

  /** @param job trabajo reclamado
   * @param activate activacion a ejecutar bajo el candado del claim
   * @return documento activado, o vacio si se perdio el claim */
  @Transactional
  public java.util.Optional<RagDocument> activateOwned(
      RagIngestionJob job, Supplier<RagDocument> activate) {
    return owns(job) ? java.util.Optional.of(activate.get()) : java.util.Optional.empty();
  }

  /** Cierra el trabajo como SUCCEEDED y publica {@code MATERIAL_INDEXED}
   * (#7444). Si el material se retiró mientras se indexaba, no publica nada.
   * @param job trabajo indexado
   * @param document versión indexada, o la ya existente si era un reproceso
   * @param reportedVersion versión a declarar indexada (la decide el indexador)
   * @return {@code true} si cerró el trabajo y encoló el evento */
  @Transactional
  public boolean completeAndReport(
      RagIngestionJob job, RagDocument document, int reportedVersion) {
    if (!owns(job) || !jobs.markSucceeded(job.id(), document.id())) {
      return false;
    }
    // Solo los trabajos del contrato de ingesta por referencia (FILE con
    // mediaType,
    // o LINK/VIDEO) notifican a Cursos; los previos a la referencia se
    // gestionan
    // por la API y no tienen a quién avisarle.
    if (!reportsResultToCourses(job) || isNoAiResultReported(job.id())) {
      return true;
    }
    // Idempotencia de publicación por material y versión (#7611): la barrera
    // dura
    // es el índice único parcial de V98 junto al ON CONFLICT del insert. Si el
    // resultado ya existía, el insert no escribe y no se registra la métrica.
    // Key materialId (contrato con Tema 02): ordena los resultados de un mismo
    // material, que es lo que Cursos reconcilia. El reportedVersion lo decide
    // el
    // indexador (#7611): cuando el trabajo quedó superado por una versión
    // activa
    // más nueva, no se anuncia la versión del job con el chunkCount de esa
    // otra.
    boolean queued =
        withJobCorrelation(
            job,
            () ->
                eventProducer.enqueueResultForCourse(
                    KafkaTopics.LLM_EVENTS,
                    job.contentId(),
                    RagIngestionJobWorker.MATERIAL_INDEXED,
                    new MaterialIndexedPayload(
                        job.contentId(), reportedVersion, job.courseCohortId(),
                        document.chunkCount()),
                    job.courseCohortId()));
    if (queued) {
      RagCommittedObservation.record(() -> metrics.recordMaterialResult("indexed", null));
    }
    return true;
  }

  // Un trabajo por referencia no se puede reintentar (markFailed purga la URL
  // prefirmada y solo Cursos puede republicar): su FAILED es terminal y publica
  // MATERIAL_INDEXING_FAILED (#7610). Los previos al contrato siguen
  // reintentables por la API y no publican nada.
  /** @param job trabajo a marcar como FAILED
   * @param attempts intentos consumidos
   * @param reason causa legible
   * @param details código estable de fallo */
  @Transactional
  public void reportFailed(
      RagIngestionJob job, int attempts, String reason, String details) {
    reportFailed(job, attempts, reason, details,
        RagJobFailureClassifier.diagnosticFromDetails(details, null));
  }

  /** @param job trabajo reclamado
   * @param attempts intentos consumidos
   * @param reason codigo de error
   * @param details codigo para metricas
   * @param diagnostic diagnostico para el evento */
  @Transactional
  public void reportFailed(
      RagIngestionJob job, int attempts, String reason, String details,
      MaterialFailureDiagnostic diagnostic) {
    if (!owns(job) || !jobs.markFailed(job.id(), attempts, reason)) {
      return;
    }
    RagMaterialMetricContext context = RagMaterialMetricContext.from(job).orElse(null);
    RagCommittedObservation.record(() -> metrics.recordIngestionFailure(
        context, job.sourceType().name(), RagFailureReason.fromDetails(details)));
    RagCommittedObservation.record(() -> metrics.recordJobStateTransition(context, RagJobState.FAILED));
    publish(job, diagnostic);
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
    RecoveredJobs recovered = jobs.recoverStaleRunning(staleBefore, maxAttempts, retryDelay);
    for (RagIngestionJob job : recovered.requeued()) {
      RagMaterialMetricContext context = RagMaterialMetricContext.from(job).orElse(null);
      RagCommittedObservation.record(() -> metrics.recordJobStateTransition(context, RagJobState.QUEUED));
    }
    for (RagIngestionJob job : recovered.discarded()) {
      RagMaterialMetricContext context = RagMaterialMetricContext.from(job).orElse(null);
      RagCommittedObservation.record(() -> metrics.recordIngestionFailure(
        context, job.sourceType().name(), RagFailureReason.fromDetails(details)));
      RagCommittedObservation.record(() -> metrics.recordJobStateTransition(context, RagJobState.DEAD_LETTER));
      publish(job, details);
    }
    return recovered.discarded();
  }

  /** @param job trabajo fallido
   * @param details código estable del tipo de fallo, sin URL ni excepción */
  private void publish(RagIngestionJob job, String details) {
    if (!reportsResultToCourses(job) || isNoAiResultReported(job.id())) {
      // Un trabajo legacy (FILE sin media_type) no tiene a quién notificar: es
      // el
      // único criterio de emisión, compartido por las cuatro rutas de cierre.
      return;
    }
    // Idempotencia de publicación por material y versión (#7611): la barrera
    // dura
    // es el índice único parcial de V98 junto al ON CONFLICT del insert. Un
    // reproceso o reintento no encola un segundo MATERIAL_INDEXING_FAILED.
    // Key materialId, igual que MATERIAL_INDEXED (contrato con Tema 02): los
    // dos
    // resultados de un material quedan en la misma partición.
    publish(job, RagJobFailureClassifier.diagnosticFromDetails(details, null));
  }

  private void publish(RagIngestionJob job, MaterialFailureDiagnostic diagnostic) {
    if (!reportsResultToCourses(job) || isNoAiResultReported(job.id())) {
      return;
    }
    MaterialIndexingFailureReason failureReason =
        MaterialIndexingFailureReason.fromDetails(diagnostic.reason());
    boolean queued =
        withJobCorrelation(
            job,
            () ->
                eventProducer.enqueueResultForCourse(
                    KafkaTopics.LLM_EVENTS,
                    job.contentId(),
                    RagIngestionJobWorker.MATERIAL_INDEXING_FAILED,
                    new MaterialIndexingFailedPayload(
                        job.contentId(),
                        job.version(),
                        job.courseCohortId(),
                        failureReason,
                        diagnostic.subReason(),
                        diagnostic.humanHint()),
                    job.courseCohortId()));
    if (queued) {
      RagCommittedObservation.record(() -> metrics.recordMaterialResult("failed", failureReason.name()));
    }
  }

  /** Reencola solo la generación vigente, sin modificar el trabajo de otro worker.
   * @param job generación reclamada
   * @param attempts intentos consumidos
   * @param next instante del próximo intento
   * @param reason código seguro
   * @return si se reencoló */
  @Transactional
  public boolean requeueOwned(RagIngestionJob job, int attempts, OffsetDateTime next, String reason) {
    if (queue == null || !queue.lockClaim(job)) {
      return false;
    }
    queue.requeue(job.id(), attempts, next, reason);
    return true;
  }

  private boolean owns(RagIngestionJob job) {
    return queue == null || queue.lockClaim(job);
  }

  /** Limpieza local bajo fencing; no ejecuta HTTP ni IA.
   * @param job generación terminada
   * @param release borrado del staging local */
  @Transactional
  public void releaseOwned(RagIngestionJob job, Runnable release) {
    if (queue != null && queue.lockCleanup(job)) {
      release.run();
    }
  }

  /** Un trabajo del contrato de ingesta por referencia con Cursos reporta
   * resultado. LINK/VIDEO no llevan {@code media_type} (por contrato) pero sí son
   * del contrato; un FILE sin {@code media_type} es un trabajo legacy de la API y
   * no tiene a quién notificar.
   * @param job trabajo a cerrar
   * @return {@code true} si hay que publicar su resultado a Cursos */
  private static boolean reportsResultToCourses(RagIngestionJob job) {
    return job.sourceType() != SourceType.SECTION
        && (job.sourceType() != SourceType.FILE || job.source().mediaType() != null);
  }

  /** Publica con la correlación del trabajo, no la del hilo. El worker corre
   * en el scheduler, sin MDC, así que sin esto el outbox abriría una traza
   * nueva y se perdería el vínculo con el evento que originó la ingesta.
   * @param job trabajo cuyo resultado se publica
   * @param publication escritura en el outbox que reporta si insertó
   * @return si la publicación insertó una fila nueva */
  private static boolean withJobCorrelation(RagIngestionJob job, BooleanSupplier publication) {
    String previousRequestId = MDC.get(TraceContext.REQUEST_ID_MDC_KEY);
    String previousTraceparent = MDC.get(TraceContext.TRACEPARENT_MDC_KEY);
    if (job.requestId() != null) {
      MDC.put(TraceContext.REQUEST_ID_MDC_KEY, job.requestId());
    }
    if (job.traceparent() != null) {
      MDC.put(TraceContext.TRACEPARENT_MDC_KEY, job.traceparent());
    }
    try {
      return publication.getAsBoolean();
    } finally {
      restore(TraceContext.REQUEST_ID_MDC_KEY, previousRequestId);
      restore(TraceContext.TRACEPARENT_MDC_KEY, previousTraceparent);
    }
  }

  /** @param jobId identificador del trabajo
   * @return si el trabajo ya reportó resultado chunk_count=0 por estar sin IA */
  private boolean isNoAiResultReported(UUID jobId) {
    return queue != null && queue.isNoAiResultReported(jobId);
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
