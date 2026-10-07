package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagFailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Métricas de observabilidad del subsistema RAG (HU #4008, tareas #4009 y #4010).
 * Publica métricas en Prometheus con etiquetas de valores cerrados;
 * los identificadores de cohorte y documento NO van como etiquetas
 * sino al log estructurado vía MDC y a eventos de plataforma.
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

  /** Transiciones de estado de trabajos de ingesta asíncrona. */
  static final String INGESTION_JOBS = "llm.rag.ingestion.jobs";

  /** Duración total de resolución de la consulta RAG en el tutor. */
  static final String QUERY_DURATION = "llm.rag.query.duration";

  /** Duración de la búsqueda semántica vectorial. */
  static final String RETRIEVAL_DURATION = "llm.rag.retrieval.duration";

  /** Distribución de puntajes de similitud de fragmentos recuperados. */
  static final String RETRIEVAL_SIMILARITY = "llm.rag.retrieval.similarity";

  /** Cantidad de fragmentos recuperados por consulta. */
  static final String RETRIEVAL_CHUNKS = "llm.rag.retrieval.chunks";

  /** Alertas de índices de material sin activar tras cierto tiempo. */
  static final String UNACTIVATED_INDICES = "llm.rag.unactivated.indices";

  /** Trabajos de ingesta actualmente en ejecución (gauge para la alerta de worker
   * estancado, #4010). */
  static final String INGESTION_RUNNING = "llm.rag.ingestion.running";

  /** Páginas escaneadas omitidas por agotar el presupuesto de OCR (HU #3989, B1). */
  static final String INGESTION_OCR_TRUNCATED = "llm.rag.ingestion.ocr.truncated";

  /** Nombre del tag source_type. */
  private static final String TAG_SOURCE_TYPE = "source_type";

  /** Nombre del tag status. */
  private static final String TAG_STATUS = "status";

  /** Nombre del tag reason. */
  private static final String TAG_REASON = "reason";

  /** Registro Micrometer, o {@code null} si no hay uno. */
  private final MeterRegistry meters;

  /** Cantidad de trabajos de ingesta actualmente en ejecución. */
  private final AtomicInteger runningJobs = new AtomicInteger();

  /** Evita registrar el gauge más de una vez sobre el mismo registro. */
  private volatile boolean runningGaugeRegistered;

  /** Constructor sin registro: no cuenta nada. */
  public RagMetrics() {
    this(null);
  }

  /** @param metersParam registro Micrometer, o {@code null} si no hay uno */
  @Autowired
  public RagMetrics(@Autowired(required = false) MeterRegistry metersParam) {
    this.meters = metersParam;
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

  /** Registra fragmentos creados e indexados.
   * @param count cantidad de fragmentos
   * @param sourceType tipo de origen */
  public void recordChunksCreated(int count, String sourceType) {
    if (meters != null && count > 0) {
      meters.counter(INGESTION_CHUNKS, TAG_SOURCE_TYPE, normalizeTag(sourceType)).increment(count);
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
      meters.counter(INGESTION_JOBS, "state", state.name().toLowerCase(Locale.ROOT)).increment();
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
