package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagModality;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Métricas de observabilidad del RAG (HU #4008, tareas #4009/#4010). Publica en
 * Prometheus etiquetas de valores cerrados; los ids de cohorte/documento van al
 * log estructurado por MDC, no como etiquetas de los agregados. Excepción acotada:
 * `llm.rag.ingestion.material.*` etiqueta `materialId`/`version` (tope max-pairs).
 */
@Component
public final class RagMetrics {

  /** Respuestas del chat RAG que se abstuvieron, por motivo. */
  static final String ABSTENTIONS = "llm.rag.abstentions";

  /** Páginas extraídas durante la ingesta. */
  static final String INGESTION_PAGES = "llm.rag.ingestion.pages";

  /** Fragmentos creados e indexados durante la ingesta. */
  static final String INGESTION_CHUNKS = "llm.rag.ingestion.chunks";

  /** Duración de la extracción e indexación de material. */
  static final String INGESTION_DURATION = "llm.rag.ingestion.duration";

  /** Fallos ocurridos durante la ingesta de material. */
  static final String INGESTION_FAILURES = "llm.rag.ingestion.failures";

  /** Transiciones de estado de trabajos de ingesta asíncrona (contador). */
  static final String INGESTION_JOB_TRANSITIONS = "llm.rag.ingestion.job.transitions";

  /** Trabajos de ingesta por estado accionable (queued/running/failed), derivado
   * de la tabla {@code rag_ingestion_jobs} (gauge, auditoría EP-09, T02). */
  static final String INGESTION_JOBS = "llm.rag.ingestion.jobs";

  /** Eventos de {@code courses.events} rechazados en la validación del envelope,
   * por motivo cerrado (auditoría EP-09, T01). */
  static final String EVENTS_REJECTED = "llm.rag.ingestion.events.rejected";

  /** Estados accionables que expone el gauge de cola derivado de la tabla
   * (auditoría EP-09, T02): los terminales acumulativos (succeeded, dead_letter)
   * quedan fuera para que el gauge vuelva a cero al vaciarse la cola. */
  private static final List<RagJobState> QUEUE_STATES =
      List.of(RagJobState.QUEUED, RagJobState.RUNNING, RagJobState.FAILED);

  /** Duración total de resolución de la consulta RAG en el tutor. */
  static final String QUERY_DURATION = "llm.rag.query.duration";

  /** Duración de la búsqueda semántica vectorial. */
  static final String RETRIEVAL_DURATION = "llm.rag.retrieval.duration";

  /** Distribución de puntajes de similitud de fragmentos recuperados. */
  static final String RETRIEVAL_SIMILARITY = "llm.rag.retrieval.similarity";

  /** Cantidad de fragmentos recuperados por consulta. */
  static final String RETRIEVAL_CHUNKS = "llm.rag.retrieval.chunks";

  /** Consultas del chat sin IA recuperadas con el vector en proceso (no léxico). */
  static final String LOCAL_RETRIEVAL = "llm.rag.retrieval.local";

  /** Alertas de índices de material sin activar tras cierto tiempo. */
  static final String UNACTIVATED_INDICES = "llm.rag.unactivated.indices";

  /** Trabajos de ingesta actualmente en ejecución (gauge para la alerta de worker
   * estancado, #4010). */
  static final String INGESTION_RUNNING = "llm.rag.ingestion.running";

  /** Páginas escaneadas omitidas por agotar el presupuesto de OCR (HU #3989, B1). */
  static final String INGESTION_OCR_TRUNCATED = "llm.rag.ingestion.ocr.truncated";

  /** OCR habilitado pero sin tessdata o idiomas disponibles (no se invoca el nativo). */
  static final String OCR_UNAVAILABLE = "llm.rag.ocr.unavailable";

  /** Fragmentos visuales descartados por identidad repetida (SDD 09, D4). */
  static final String VISUAL_DUPLICATE_DISCARDED = "llm.rag.visual.duplicate.discarded";

  /** Visuales casi duplicados que no cumplen la identidad determinística; se
   * reportan para revisión humana y no se borran (SDD 09, D4). */
  static final String VISUAL_NEAR_DUPLICATE = "llm.rag.visual.near.duplicate";

  /** Fragmentos descartados por ser tabla sin prosa (SDD 09, D6). */
  static final String TABLE_WITHOUT_PROSE = "llm.rag.ingestion.table.without.prose";

  /** Valor del tag {@code failure_reason} de un resultado exitoso: mantiene el
   * mismo set de tags que las series de fallo, para que Prometheus no rechace
   * la métrica por etiquetas inconsistentes. */
  static final String MATERIAL_RESULT_NO_FAILURE = "none";

  /** Bloqueos del proveedor de captions al extraer la transcripción de un
   * VIDEO (HU 4477): cuenta los fallos transitorios que se reintentan. */
  static final String VIDEO_TRANSCRIPT_BLOCKED = "llm.rag.video.transcript.blocked";
  /** Materiales publicados con una ventana de disponibilidad ilegible (SDD 18). */
  static final String SECTION_WINDOW_IGNORED = "llm.rag.section.availability.ignored";

  /** Artefactos de recuperación escritos por la indexación (LLM-EP09-H10, T6). */
  static final String INDEX_ARTIFACTS = "llm.rag.index.artifacts";

  /** Duración de la escritura del índice por motor (LLM-EP09-H10, T6). */
  static final String INDEX_DURATION = "llm.rag.index.duration";

  /** Modalidad de recuperación usada por el chat RAG (LLM-EP09-H10, T14). */
  static final String MODALITY = "llm.rag.modality";

  /** Degradaciones del chat RAG (fallback CON IA → SIN IA, LLM-EP09-H10, T14). */
  static final String FALLBACK = "llm.rag.fallback";

  /** Nombre del tag de modalidad de recuperación. */
  static final String TAG_MODE = "mode";

  /** Nombre del tag del motivo de degradación. */
  static final String TAG_CAUSE = "cause";

  /** Nombre del tag de motor de indexación. */
  static final String TAG_MOTOR = "motor";

  /** Métricas de detalle por material y versión, acotadas por instancia (#7619). */
  static final String MATERIAL_PREFIX = "llm.rag.ingestion.material.";

  /** Pares de material y versión actualmente admitidos. */
  static final String MATERIAL_DETAIL_ACTIVE = MATERIAL_PREFIX + "detail.active";
  /** Capacidad de pares de material y versión por instancia. */
  static final String MATERIAL_DETAIL_CAPACITY = MATERIAL_PREFIX + "detail.capacity";
  /** Operaciones cuyo detalle no pudo registrarse. */
  static final String MATERIAL_DETAIL_OMITTED = MATERIAL_PREFIX + "detail.omitted";
  /** Pares de detalle que vencieron por inactividad. */
  static final String MATERIAL_DETAIL_EXPIRED = MATERIAL_PREFIX + "detail.expired";

  /** Resultados terminales publicados por el contrato de ingesta por referencia. */
  static final String MATERIAL_RESULTS = MATERIAL_PREFIX + "results";
  /** Trabajos terminales observados en la ventana del monitor. */
  static final String OBSERVATION_RESULTS = "llm.rag.ingestion.observation.results";
  /** Fallos terminales observados en la ventana del monitor. */
  static final String OBSERVATION_FAILURES = "llm.rag.ingestion.observation.failures";
  /** Trabajos terminales sin resultado en el outbox después de la gracia. */
  static final String OBSERVATION_MISSING = "llm.rag.ingestion.observation.missing.results";
  /** Resultados persistidos en outbox que aún no llegaron a Kafka. */
  static final String OBSERVATION_OUTBOX_DELAYED = "llm.rag.ingestion.observation.outbox.delayed";
  /** Salud del último ciclo del monitor de resultados. */
  static final String OBSERVATION_HEALTH = "llm.rag.ingestion.observation.health";

  /** Tope predeterminado de pares de detalle admitidos. */
  private static final int DEFAULT_MATERIAL_METRICS_MAX_PAIRS = 1000;
  /** Retención predeterminada de un par de detalle sin actividad. */
  private static final Duration DEFAULT_MATERIAL_METRICS_IDLE_TTL = Duration.ofHours(24);
  /** Cantidad de tags propios de un par material/versión. */
  private static final int MATERIAL_IDENTITY_TAG_COUNT = 4;
  /** Índice del nombre del tag de material. */
  private static final int MATERIAL_ID_TAG_INDEX = 0;
  /** Índice del valor del tag de material. */
  private static final int MATERIAL_VALUE_TAG_INDEX = 1;
  /** Índice del nombre del tag de versión. */
  private static final int VERSION_TAG_INDEX = 2;
  /** Índice del valor del tag de versión. */
  private static final int VERSION_VALUE_TAG_INDEX = 3;

  /** Nombre del tag source_type. */
  private static final String TAG_SOURCE_TYPE = "source_type";

  /** Nombre del tag status. */
  private static final String TAG_STATUS = "status";

  /** Nombre del tag reason. */
  private static final String TAG_REASON = "reason";
  /** Nombre del tag de identidad de material. */
  private static final String TAG_MATERIAL_ID = "materialId";
  /** Nombre del tag de versión de material. */
  private static final String TAG_VERSION = "version";

  /** Registro Micrometer, o {@code null} si no hay uno. */
  private final MeterRegistry meters;
  /** Reloj inyectable para medir la inactividad de las series. */
  private final Clock clock;
  /** Máximo de pares de detalle que admite esta instancia. */
  private final int materialMetricsMaxPairs;
  /** Tiempo de inactividad antes de retirar una serie de detalle. */
  private final Duration materialMetricsIdleTtl;
  /** Meters registrados para cada par de detalle. */
  private final Map<RagMaterialMetricContext, MaterialMeters> materialMeters =
      new ConcurrentHashMap<>();
  /** Exclusión mutua para admisión, expiración y contadores de pares. */
  private final Object materialMetersLock = new Object();
  /** Cantidad de pares admitidos que expone el gauge de capacidad. */
  private final AtomicInteger activeMaterialPairs = new AtomicInteger();
  /** Indica si los gauges de capacidad se registraron en el registry. */
  private volatile boolean materialGaugesRegistered;

  /** Cantidad de trabajos de ingesta actualmente en ejecución. */
  private final AtomicInteger runningJobs = new AtomicInteger();

  /** Evita registrar el gauge más de una vez sobre el mismo registro. */
  private volatile boolean runningGaugeRegistered;

  /** Conteo actual por estado accionable, expuesto por el gauge de cola. */
  private final Map<RagJobState, AtomicLong> queueStateCounts = new ConcurrentHashMap<>();

  /** Evita registrar el gauge de cola más de una vez. */
  private volatile boolean queueGaugeRegistered;

  /** Snapshot de resultados terminales dentro de la ventana de observación. */
  private final AtomicLong observedResults = new AtomicLong();
  /** Snapshot de fallos terminales dentro de la ventana de observación. */
  private final AtomicLong observedFailures = new AtomicLong();
  /** Snapshot de resultados ausentes luego del período de gracia. */
  private final AtomicLong observedMissingResults = new AtomicLong();
  /** Snapshot de eventos resultado pendientes de publicación. */
  private final AtomicLong observedOutboxDelayed = new AtomicLong();
  /** Estado del último ciclo del monitor. */
  private final AtomicInteger observationHealthy = new AtomicInteger(1);
  /** Evita registrar los gauges del monitor más de una vez. */
  private volatile boolean observationGaugesRegistered;

  /** Constructor sin registro: no cuenta nada. */
  public RagMetrics() {
    this((MeterRegistry) null, Clock.systemUTC(), DEFAULT_MATERIAL_METRICS_MAX_PAIRS,
        DEFAULT_MATERIAL_METRICS_IDLE_TTL);
  }

  /** Constructor útil para pruebas sin contexto Spring.
   * @param metersParam registro Micrometer, o {@code null} si no hay uno */
  public RagMetrics(MeterRegistry metersParam) {
    this(metersParam, Clock.systemUTC(), DEFAULT_MATERIAL_METRICS_MAX_PAIRS,
        DEFAULT_MATERIAL_METRICS_IDLE_TTL);
  }

  /**
   * @param metersProvider proveedor del registro Micrometer (puede no existir)
   * @param clockParam reloj para la inactividad de las series
   * @param maxPairsParam capacidad máxima de pares de detalle
   * @param idleTtlParam tiempo máximo sin actividad de un par de detalle
   */
  @Autowired
  public RagMetrics(
      ObjectProvider<MeterRegistry> metersProvider,
      Clock clockParam,
      @Value("${llm.rag.observability.material-metrics.max-pairs:1000}") int maxPairsParam,
      @Value("${llm.rag.observability.material-metrics.idle-ttl:PT24H}") Duration idleTtlParam) {
    this(metersProvider.getIfAvailable(), clockParam, maxPairsParam, idleTtlParam);
  }

  /** Constructor canónico; los públicos delegan acá.
   * @param metersParam registro Micrometer, o {@code null} si no hay uno
   * @param clockParam reloj para la inactividad de las series
   * @param maxPairsParam capacidad máxima de pares de detalle
   * @param idleTtlParam tiempo máximo sin actividad de un par de detalle */
  public RagMetrics(
      MeterRegistry metersParam,
      Clock clockParam,
      int maxPairsParam,
      Duration idleTtlParam) {
    this.meters = metersParam;
    this.clock = clockParam == null ? Clock.systemUTC() : clockParam;
    this.materialMetricsMaxPairs = Math.max(1, maxPairsParam);
    this.materialMetricsIdleTtl =
        idleTtlParam == null || idleTtlParam.isNegative() || idleTtlParam.isZero()
            ? DEFAULT_MATERIAL_METRICS_IDLE_TTL : idleTtlParam;
  }

  /** Registra una abstención de respuesta por un motivo cerrado.
   * @param reason motivo de la abstención */
  public void recordAbstention(AbstentionReason reason) {
    if (meters != null && reason != null) {
      meters.counter(ABSTENTIONS, TAG_REASON, reason.tag()).increment();
    }
  }

  /** Registra páginas extraídas durante la ingesta.
   * @param count cantidad de páginas extraídas
   * @param sourceType tipo de origen (file, link, video)
   * @param route ruta de extracción utilizada */
  public void recordPagesExtracted(int count, String sourceType, String route) {
    if (meters != null && count > 0) {
      meters.counter(
          INGESTION_PAGES,
          TAG_SOURCE_TYPE, normalizeTag(sourceType),
          "route", normalizeTag(route))
          .increment(count);
    }
  }

  /** Registra páginas de una ingesta por referencia, sin alterar el agregado.
   * @param context identidad del material
   * @param count cantidad de páginas
   * @param sourceType tipo de origen
   * @param route ruta de extracción */
  public void recordPagesExtracted(
      RagMaterialMetricContext context, int count, String sourceType, String route) {
    recordPagesExtracted(count, sourceType, route);
    MaterialMeters state = materialMetersFor(context);
    if (state != null && count > 0) {
      state.counter("pages", TAG_SOURCE_TYPE, normalizeTag(sourceType), "route", normalizeTag(route))
          .increment(count);
    }
  }

  /** Registra fragmentos creados e indexados.
   * @param count cantidad de fragmentos
   * @param sourceType tipo de origen */
  public void recordChunksCreated(int count, String sourceType) {
    if (meters != null && count > 0) {
      meters.counter(INGESTION_CHUNKS, TAG_SOURCE_TYPE, normalizeTag(sourceType)).increment(count);
    }
  }

  /**
   * Registra chunks de una ingesta por referencia, sin alterar el agregado.
   * @param context identidad del material
   * @param count cantidad de chunks
   * @param sourceType tipo de origen
   */
  public void recordChunksCreated(RagMaterialMetricContext context, int count, String sourceType) {
    recordChunksCreated(count, sourceType);
    MaterialMeters state = materialMetersFor(context);
    if (state != null && count > 0) {
      state.counter("chunks", TAG_SOURCE_TYPE, normalizeTag(sourceType)).increment(count);
    }
  }

  /** Registra la duración de la ingesta de un material.
   * @param duration tiempo transcurrido
   * @param sourceType tipo de origen
   * @param status estado resultante de la ingesta (success, failure) */
  public void recordIngestionDuration(Duration duration, String sourceType, String status) {
    if (meters != null && duration != null) {
      Timer.builder(INGESTION_DURATION)
          .tag(TAG_SOURCE_TYPE, normalizeTag(sourceType))
          .tag(TAG_STATUS, normalizeTag(status))
          .register(meters)
          .record(duration);
    }
  }

  /**
   * Registra duración de una ingesta por referencia, sin alterar el agregado.
   * @param context identidad del material
   * @param duration tiempo transcurrido
   * @param sourceType tipo de origen
   * @param status estado de la ingesta
   */
  public void recordIngestionDuration(
      RagMaterialMetricContext context, Duration duration, String sourceType, String status) {
    recordIngestionDuration(duration, sourceType, status);
    MaterialMeters state = materialMetersFor(context);
    if (state != null && duration != null) {
      state.timer("duration", TAG_SOURCE_TYPE, normalizeTag(sourceType), TAG_STATUS,
          normalizeTag(status)).record(duration);
    }
  }

  /** Registra un fallo en la ingesta con su causa raíz cerrada.
   * @param sourceType tipo de origen
   * @param reason causa raíz del fallo */
  public void recordIngestionFailure(String sourceType, RagFailureReason reason) {
    if (meters != null && reason != null) {
      meters.counter(
          INGESTION_FAILURES,
          TAG_SOURCE_TYPE, normalizeTag(sourceType),
          TAG_REASON, reason.tag())
          .increment();
    }
  }

  /**
   * Registra un fallo de una ingesta por referencia, sin alterar el agregado.
   * @param context identidad del material
   * @param sourceType tipo de origen
   * @param reason causa raíz cerrada
   */
  public void recordIngestionFailure(
      RagMaterialMetricContext context, String sourceType, RagFailureReason reason) {
    recordIngestionFailure(sourceType, reason);
    MaterialMeters state = materialMetersFor(context);
    if (state != null && reason != null) {
      state.counter("failures", TAG_SOURCE_TYPE, normalizeTag(sourceType), TAG_REASON, reason.tag())
          .increment();
    }
  }

  /** Marca el inicio de un trabajo de ingesta en ejecución (gauge {@code
   * llm.rag.ingestion.running}). Se debe compensar con {@link #markJobFinished()}. */
  public void markJobRunning() {
    adjustRunning(1);
  }

  /** Marca la finalización de un trabajo de ingesta en ejecución. */
  public void markJobFinished() {
    adjustRunning(-1);
  }

  /** Registra que el presupuesto de OCR se agotó y quedaron escaneadas sin texto
   * (HU #3989, B1). */
  public void recordOcrTruncated() {
    if (meters != null) {
      meters.counter(INGESTION_OCR_TRUNCATED).increment();
    }
  }

  /** Registra que el OCR está habilitado pero su tessdata no está disponible
   * (HU OCR): cardinalidad cerrada por {@code reason}, sin rutas ni datos.
   * @param reason motivo cerrado de la indisponibilidad */
  public void recordOcrUnavailable(String reason) {
    if (meters != null && reason != null) {
      meters.counter(OCR_UNAVAILABLE, TAG_REASON, reason).increment();
    }
  }

  /** Registra un fragmento visual descartado por duplicado determinístico. */
  public void recordVisualDuplicateDiscarded() {
    if (meters != null) {
      meters.counter(VISUAL_DUPLICATE_DISCARDED).increment();
    }
  }

  /** Registra un visual casi duplicado que no se borra (SDD 09, P4). */
  public void recordVisualNearDuplicate() {
    if (meters != null) {
      meters.counter(VISUAL_NEAR_DUPLICATE).increment();
    }
  }

  /** @param count fragmentos descartados por ser tabla sin prosa */
  public void recordTablesWithoutProse(int count) {
    if (meters != null && count > 0) {
      meters.counter(TABLE_WITHOUT_PROSE).increment(count);
    }
  }

  /** Registra un bloqueo del proveedor al extraer la transcripción de un VIDEO
   * (HU 4477). El fallo es transitorio: se reintenta con backoff. */
  public void recordVideoTranscriptBlocked() {
    if (meters != null) {
      meters.counter(VIDEO_TRANSCRIPT_BLOCKED).increment();
    }
  }

  /** Registra un material publicado cuya ventana de disponibilidad no se pudo
   * leer (SDD 18): se ingesta igual, sin restricción, y esto lo deja visible. */
  public void recordSectionWindowIgnored() {
    if (meters != null) {
      meters.counter(SECTION_WINDOW_IGNORED).increment();
    }
  }

  /** Registra los artefactos escritos por la indexación, por motor
   * (LLM-EP09-H10, tarea T6).
   * @param motor motor que escribió el artefacto (vector, lexical)
   * @param count cantidad de fragmentos indexados
   * @param status resultado de la escritura (success, failure) */
  public void recordIndexArtifacts(String motor, int count, String status) {
    if (meters != null && count > 0) {
      meters.counter(
          INDEX_ARTIFACTS,
          TAG_MOTOR, normalizeTag(motor),
          TAG_STATUS, normalizeTag(status))
          .increment(count);
    }
  }

  /** Registra la duración de la escritura del índice de un motor
   * (LLM-EP09-H10, tarea T6).
   * @param motor motor de indexación
   * @param duration tiempo transcurrido */
  public void recordIndexDuration(String motor, Duration duration) {
    if (meters != null && duration != null) {
      Timer.builder(INDEX_DURATION)
          .tag(TAG_MOTOR, normalizeTag(motor))
          .register(meters)
          .record(duration);
    }
  }

  /** Registra la modalidad de recuperación usada por una consulta del chat RAG
   * (LLM-EP09-H10, tarea T14).
   * @param modality modalidad efectivamente usada */
  public void recordModality(RagModality modality) {
    if (meters != null && modality != null) {
      meters.counter(MODALITY, TAG_MODE, normalizeTag(modality.name())).increment();
    }
  }

  /** Registra una degradación del chat RAG (LLM-EP09-H10, tarea T14).
   * @param cause motivo de la degradación ({@code embedding} o {@code model}) */
  public void recordFallback(String cause) {
    if (meters != null) {
      meters.counter(FALLBACK, TAG_CAUSE, normalizeTag(cause)).increment();
    }
  }

  /** Registra una consulta del chat sin IA recuperada con el vector en proceso.
   * Complementa la modalidad {@code SIN_IA} (respuesta sin modelo), que también
   * cubre el camino léxico. */
  public void recordLocalRetrieval() {
    if (meters != null) {
      meters.counter(LOCAL_RETRIEVAL).increment();
    }
  }

  private void adjustRunning(int delta) {
    if (meters == null) {
      return;
    }
    if (!runningGaugeRegistered) {
      Gauge.builder(INGESTION_RUNNING, runningJobs, AtomicInteger::get).register(meters);
      runningGaugeRegistered = true;
    }
    runningJobs.addAndGet(delta);
  }

  /** Registra la transición de estado de un trabajo de ingesta.
   * @param state estado actual del trabajo */
  public void recordJobStateTransition(RagJobState state) {
    if (meters != null && state != null) {
      meters.counter(INGESTION_JOB_TRANSITIONS, "state", state.name().toLowerCase(Locale.ROOT))
          .increment();
    }
  }

  /**
   * Registra una transición de una ingesta por referencia, sin alterar el agregado.
   * @param context identidad del material
   * @param state estado actual del trabajo
   */
  public void recordJobStateTransition(RagMaterialMetricContext context, RagJobState state) {
    recordJobStateTransition(state);
    MaterialMeters detail = materialMetersFor(context);
    if (detail != null && state != null) {
      detail.counter("jobs", "state", state.name().toLowerCase(Locale.ROOT)).increment();
    }
  }

  /** Registra el dead-letter de un evento de {@code courses.events} por motivo
   * cerrado (EP-09 T01; ampliado en IMP-05): envelope y demás descartes del
   * listener, para que ninguno quede sin alerta.
   * @param reason motivo cerrado del rechazo (p. ej. {@code traceparent}) */
  public void recordEventRejected(String reason) {
    if (meters != null && reason != null) {
      meters.counter(EVENTS_REJECTED, TAG_REASON, normalizeTag(reason)).increment();
    }
  }

  /** Actualiza el gauge de la cola de ingesta con los conteos reales por estado
   * de la tabla {@code rag_ingestion_jobs} (auditoría EP-09, T02). A diferencia
   * del contador de transiciones, refleja la profundidad actual y vuelve a cero
   * cuando la cola se vacía.
   * @param counts cantidad de trabajos por estado accionable */
  public void recordIngestionQueueState(Map<RagJobState, Long> counts) {
    if (meters == null) {
      return;
    }
    registerQueueGauges();
    for (RagJobState state : QUEUE_STATES) {
      AtomicLong value = queueStateCounts.get(state);
      if (value != null) {
        Long count = counts == null ? null : counts.get(state);
        value.set(count == null ? 0L : Math.max(0L, count));
      }
    }
  }

  private synchronized void registerQueueGauges() {
    if (queueGaugeRegistered) {
      return;
    }
    for (RagJobState state : QUEUE_STATES) {
      registerQueueGauge(state);
    }
    queueGaugeRegistered = true;
  }

  private void registerQueueGauge(RagJobState state) {
    AtomicLong value = new AtomicLong();
    queueStateCounts.put(state, value);
    Gauge.builder(INGESTION_JOBS, value, AtomicLong::get)
        .tag("state", state.name().toLowerCase(Locale.ROOT))
        .register(meters);
  }

  /**
   * Registra un resultado que el reporter dejó en el outbox.
   *
   * @param outcome resultado canónico publicado
   * @param failureReason motivo canónico de falla, si corresponde
   */
  public void recordMaterialResult(String outcome, String failureReason) {
    if (meters == null || outcome == null) {
      return;
    }
    // El tag failure_reason va siempre, con "none" cuando no hay fallo: así
    // todas las series del meter tienen el mismo set de etiquetas (Prometheus
    // rechaza la métrica si una serie omite una etiqueta que otra declara).
    String reason =
        failureReason == null || failureReason.isBlank()
            ? MATERIAL_RESULT_NO_FAILURE
            : failureReason;
    meters.counter(MATERIAL_RESULTS, "outcome", outcome, "failure_reason", reason).increment();
  }

  /** Actualiza gauges del monitor sin etiquetas de material.
   * @param results terminales
   * @param failures fallos
   * @param missingResults ausentes
   * @param delayedOutboxResults retrasados
   * @param healthy salud de la consulta */
  public void recordIngestionObservation(
      long results, long failures, long missingResults, long delayedOutboxResults, boolean healthy) {
    if (meters == null) {
      return;
    }
    registerObservationGauges();
    observedResults.set(Math.max(0, results));
    observedFailures.set(Math.max(0, failures));
    observedMissingResults.set(Math.max(0, missingResults));
    observedOutboxDelayed.set(Math.max(0, delayedOutboxResults));
    observationHealthy.set(healthy ? 1 : 0);
  }

  private synchronized void registerObservationGauges() {
    if (!observationGaugesRegistered) {
      Gauge.builder(OBSERVATION_RESULTS, observedResults, AtomicLong::get).register(meters);
      Gauge.builder(OBSERVATION_FAILURES, observedFailures, AtomicLong::get).register(meters);
      Gauge.builder(OBSERVATION_MISSING, observedMissingResults, AtomicLong::get).register(meters);
      Gauge.builder(OBSERVATION_OUTBOX_DELAYED, observedOutboxDelayed, AtomicLong::get).register(meters);
      Gauge.builder(OBSERVATION_HEALTH, observationHealthy, AtomicInteger::get).register(meters);
      observationGaugesRegistered = true;
    }
  }

  /** Elimina el detalle de métricas de una versión de material ya retirada o
   * reemplazada (auditoría EP-09, T09), para no dejar gauges huérfanos de
   * identificadores de material inexistentes.
   * @param context identidad del material a olvidar */
  public void forgetMaterialVersion(RagMaterialMetricContext context) {
    if (meters == null || context == null) {
      return;
    }
    MaterialMeters removed;
    synchronized (materialMetersLock) {
      removed = materialMeters.remove(context);
      if (removed != null) {
        activeMaterialPairs.set(materialMeters.size());
      }
    }
    if (removed != null) {
      removed.removeAll();
    }
  }

  /** Elimina series que ya no representan material recientemente activo. */
  @Scheduled(fixedDelayString = "${llm.rag.observability.material-metrics.cleanup-interval-ms:60000}")
  public void removeExpiredMaterialMetrics() {
    if (meters == null) {
      return;
    }
    Instant expiredBefore = clock.instant().minus(materialMetricsIdleTtl);
    List<MaterialMeters> expired = new java.util.ArrayList<>();
    synchronized (materialMetersLock) {
      materialMeters.entrySet().removeIf(entry -> {
        if (entry.getValue().lastSeenAt().isBefore(expiredBefore)) {
          expired.add(entry.getValue());
          return true;
        }
        return false;
      });
      activeMaterialPairs.set(materialMeters.size());
    }
    for (MaterialMeters state : expired) {
      state.removeAll();
      meters.counter(MATERIAL_DETAIL_EXPIRED).increment();
    }
  }

  private MaterialMeters materialMetersFor(RagMaterialMetricContext context) {
    if (meters == null) {
      return null;
    }
    registerMaterialGauges();
    if (context == null) {
      return null;
    }
    if (context.materialId() == null || context.materialId().isBlank() || context.version() < 1) {
      meters.counter(MATERIAL_DETAIL_OMITTED, "reason", "invalid_identity").increment();
      return null;
    }
    synchronized (materialMetersLock) {
      MaterialMeters existing = materialMeters.get(context);
      if (existing != null) {
        existing.touch(clock.instant());
        return existing;
      }
      if (materialMeters.size() >= materialMetricsMaxPairs) {
        meters.counter(MATERIAL_DETAIL_OMITTED, "reason", "capacity").increment();
        return null;
      }
      MaterialMeters admitted = new MaterialMeters(context, clock.instant());
      materialMeters.put(context, admitted);
      activeMaterialPairs.set(materialMeters.size());
      return admitted;
    }
  }

  private synchronized void registerMaterialGauges() {
    if (!materialGaugesRegistered) {
      Gauge.builder(MATERIAL_DETAIL_ACTIVE, activeMaterialPairs, AtomicInteger::get).register(meters);
      Gauge.builder(MATERIAL_DETAIL_CAPACITY, () -> materialMetricsMaxPairs).register(meters);
      materialGaugesRegistered = true;
    }
  }

  /**
   * Meters de un par material/version, removibles al expirar.
   */
  private final class MaterialMeters {
    /** Identidad inmutable que todos los meters de esta instancia comparten. */
    private final RagMaterialMetricContext context;
    /** Meters que deben retirarse junto con la identidad al vencer. */
    private final Set<Meter> registered = new HashSet<>();
    /** Última vez que una operación actualizó esta identidad. */
    private Instant lastUpdatedAt;

    MaterialMeters(RagMaterialMetricContext contextParam, Instant lastSeenParam) {
      this.context = contextParam;
      this.lastUpdatedAt = lastSeenParam;
    }

    synchronized void touch(Instant instant) {
      lastUpdatedAt = instant;
    }

    synchronized Instant lastSeenAt() {
      return lastUpdatedAt;
    }

    synchronized io.micrometer.core.instrument.Counter counter(String suffix, String... tags) {
      io.micrometer.core.instrument.Counter counter =
          meters.counter(MATERIAL_PREFIX + suffix, detailTags(tags));
      registered.add(counter);
      return counter;
    }

    synchronized Timer timer(String suffix, String... tags) {
      Timer timer = Timer.builder(MATERIAL_PREFIX + suffix).tags(detailTags(tags)).register(meters);
      registered.add(timer);
      return timer;
    }

    synchronized void removeAll() {
      for (Meter meter : registered) {
        meters.remove(meter);
      }
      registered.clear();
    }

    private String[] detailTags(String... tags) {
      String[] result = new String[tags.length + MATERIAL_IDENTITY_TAG_COUNT];
      result[MATERIAL_ID_TAG_INDEX] = TAG_MATERIAL_ID;
      result[MATERIAL_VALUE_TAG_INDEX] = context.materialId();
      result[VERSION_TAG_INDEX] = TAG_VERSION;
      result[VERSION_VALUE_TAG_INDEX] = Integer.toString(context.version());
      System.arraycopy(tags, 0, result, MATERIAL_IDENTITY_TAG_COUNT, tags.length);
      return result;
    }
  }

  /** Registra la duración total de la consulta RAG.
   * @param duration tiempo de resolución
   * @param outcome resultado (answered, abstained, error) */
  public void recordQueryDuration(Duration duration, String outcome) {
    if (meters != null && duration != null) {
      Timer.builder(QUERY_DURATION)
          .tag("outcome", normalizeTag(outcome))
          .register(meters)
          .record(duration);
    }
  }

  /** Registra la duración de la búsqueda semántica vectorial.
   * @param duration tiempo transcurrido en el retrieval
   * @param status resultado de la búsqueda (success, empty, error) */
  public void recordRetrievalDuration(Duration duration, String status) {
    if (meters != null && duration != null) {
      Timer.builder(RETRIEVAL_DURATION)
          .tag(TAG_STATUS, normalizeTag(status))
          .register(meters)
          .record(duration);
    }
  }

  /** Registra la puntuación de similitud de un fragmento recuperado.
   * @param score puntaje de similitud semántica */
  public void recordSimilarityScore(double score) {
    if (meters != null && !Double.isNaN(score) && !Double.isInfinite(score)) {
      DistributionSummary.builder(RETRIEVAL_SIMILARITY)
          .register(meters)
          .record(score);
    }
  }

  /** Registra la cantidad de fragmentos recuperados en una consulta.
   * @param count cantidad de fragmentos */
  public void recordChunksRetrieved(int count) {
    if (meters != null && count >= 0) {
      DistributionSummary.builder(RETRIEVAL_CHUNKS)
          .register(meters)
          .record(count);
    }
  }

  /** Registra una alerta por índice de material no activado. */
  public void recordUnactivatedIndexAlert() {
    if (meters != null) {
      meters.counter(UNACTIVATED_INDICES).increment();
    }
  }

  private static String normalizeTag(String tag) {
    return tag == null || tag.isBlank() ? "unknown" : tag.trim().toLowerCase(Locale.ROOT);
  }

  /** Motivo por el que el chat RAG no respondió con el material. */
  public enum AbstentionReason {
    /** No se eligió ninguna fuente autorizada ({@code BLOCKED_NO_SOURCE}). */
    NO_SOURCE,
    /** Los fragmentos recuperados no alcanzan la política de respaldo. */
    INSUFFICIENT_SUPPORT,
    /** La respuesta del modelo citaba una fuente o página no recuperada. */
    INVALID_CITATION;

    /** @return valor cerrado de la etiqueta {@code reason} (HU #4008, §4.1) */
    String tag() {
      return switch (this) {
        case NO_SOURCE -> "blocked_no_source";
        case INSUFFICIENT_SUPPORT -> "insufficient_support";
        case INVALID_CITATION -> "invalid_citation";
      };
    }
  }
}
