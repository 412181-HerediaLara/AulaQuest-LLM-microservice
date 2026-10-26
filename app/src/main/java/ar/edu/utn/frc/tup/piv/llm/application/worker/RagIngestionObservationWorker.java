package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagIngestionObservationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Observa cierres de ingesta contra el outbox sin interferir con el worker ni
 * con el relay Kafka. Un resultado ya persistido pero aún no publicado es demora
 * de entrega, no ausencia de resultado. */
@Component
public class RagIngestionObservationWorker {
  /** Horas de la ventana operativa predeterminada. */
  private static final long DEFAULT_LOOKBACK_HOURS = 24;
  /** Minutos de gracia antes de declarar ausente un resultado. */
  private static final long DEFAULT_RESULT_GRACE_MINUTES = 5;
  /** Minutos de antigüedad que indican demora del relay. */
  private static final long DEFAULT_OUTBOX_DELAY_MINUTES = 5;

  /** Registrador de evidencia operativa. */
  private static final Logger LOG = LoggerFactory.getLogger(RagIngestionObservationWorker.class);

  /** Repositorio de trabajos de ingesta. */
  private final RagIngestionObservationPort jobs;
  /** Repositorio de evidencia persistida antes del relay Kafka. */
  private final EventOutboxRepository outbox;
  /** Instrumentación agregada del monitor. */
  private final RagMetrics metrics;
  /** Fuente de tiempo inyectable para observaciones reproducibles. */
  private final Clock clock;
  /** Duración de la ventana de observación. */
  private final Duration lookback;
  /** Gracia para la persistencia del resultado terminal. */
  private final Duration resultGrace;
  /** Umbral para distinguir una entrega Kafka demorada. */
  private final Duration outboxDelay;
  /** Trabajos ya registrados mientras persista la misma ausencia. Concurrente
   * porque este worker es un singleton {@link Component} y sus ejecuciones
   * programadas pueden solaparse. */
  private final Set<UUID> alreadyReportedMissing = ConcurrentHashMap.newKeySet();

  /** Ventanas de tiempo configurables del monitor.
   * @param lookback ventana de observación
   * @param resultGrace gracia para el resultado terminal
   * @param outboxDelay umbral del relay */
  public record Windows(Duration lookback, Duration resultGrace, Duration outboxDelay) { }

  /** Construye el monitor de resultados terminales.
   * @param jobsParam trabajos
   * @param outboxParam evidencia persistida
   * @param metricsParam métricas
   * @param clockParam tiempo
   * @param windowsParam ventanas de observación */
  public RagIngestionObservationWorker(
      RagIngestionObservationPort jobsParam,
      EventOutboxRepository outboxParam,
      RagMetrics metricsParam,
      Clock clockParam,
      Windows windowsParam) {
    this.jobs = jobsParam;
    this.outbox = outboxParam;
    this.metrics = metricsParam;
    this.clock = clockParam;
    this.lookback =
        validOrDefault(windowsParam.lookback(), Duration.ofHours(DEFAULT_LOOKBACK_HOURS));
    this.resultGrace =
        validOrDefault(windowsParam.resultGrace(), Duration.ofMinutes(DEFAULT_RESULT_GRACE_MINUTES));
    this.outboxDelay =
        validOrDefault(windowsParam.outboxDelay(), Duration.ofMinutes(DEFAULT_OUTBOX_DELAY_MINUTES));
  }

  /** Ejecuta una observación agregada y deja en log la evidencia de cada ausencia. */
  @Scheduled(
      initialDelayString = "${llm.rag.observability.observation.initial-delay-ms:60000}",
      fixedDelayString = "${llm.rag.observability.observation.delay-ms:60000}")
  public void observe() {
    OffsetDateTime now = OffsetDateTime.now(clock);
    try {
      var observation = jobs.observeMaterialResults(now.minus(lookback), now.minus(resultGrace));
      long delayed = outbox.countUnpublishedMaterialResults(now.minus(outboxDelay));
      metrics.recordIngestionObservation(
          observation.results(), observation.failures(), observation.missing().size(), delayed, true);
      metrics.recordIngestionQueueState(jobs.countJobsByState());
      logMissingResults(observation.missing());
    } catch (RuntimeException failure) {
      metrics.recordIngestionObservation(0, 0, 0, 0, false);
      LOG.error("No se pudo observar los resultados de ingesta RAG", failure);
    }
  }

  private void logMissingResults(java.util.List<RagIngestionJob> missing) {
    Set<UUID> current = new HashSet<>();
    for (RagIngestionJob result : missing) {
      current.add(result.id());
      if (alreadyReportedMissing.add(result.id())) {
        LOG.error(
            "Ingesta terminal sin resultado en outbox [jobId={}, materialId={}, version={}, "
                + "state={}, courseCohortId={}, requestId={}, traceparent={}, completedAt={}]",
            result.id(), result.contentId(), result.version(), result.state(),
            result.courseCohortId(), result.requestId(), result.traceparent(), result.updatedAt());
      }
    }
    alreadyReportedMissing.retainAll(current);
  }

  private static Duration validOrDefault(Duration value, Duration defaultValue) {
    return value == null || value.isNegative() || value.isZero() ? defaultValue : value;
  }
}
