package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Métricas Micrometer del evaluador de intentos (US #4994): contadores de
 * intentos puntuados y diferidos, histograma de latencia y gauges de la cola
 * diferida. Sin datos personales en etiquetas (CA5). */
@Component
public class EvaluationMetrics {

  /** Nombre del contador de intentos evaluados con éxito. */
  public static final String ATTEMPTS_COUNTER = "llm.evaluator.attempts";
  /** Nombre del contador de intentos diferidos, etiquetado por motivo. */
  public static final String DEFERRED_COUNTER = "llm.evaluator.deferred";
  /** Nombre del contador de intentos sin nota, etiquetado por motivo. */
  public static final String NOT_EVALUATED_COUNTER = "llm.evaluator.not_evaluated";
  /** Nombre del gauge de la cola diferida, etiquetado por estado. */
  public static final String QUEUE_GAUGE = "llm.evaluator.queue";
  /** Nombre del histograma de latencia (inicio de evaluación a SCORE_CALCULATED). */
  public static final String SCORE_LATENCY = "llm.evaluator.score.latency";

  /** Nombre del contador de turnos del alumno señalados, etiquetado por señal. */
  public static final String TRANSCRIPT_SIGNALS_COUNTER = "llm.evaluator.transcript.signals";

  /** Nombre del contador de respuestas rechazadas por filtrar la rúbrica. */
  public static final String JUSTIFICATION_LEAKS_COUNTER = "llm.evaluator.justification.leaks";

  /** Nombre del contador de intentos con señal de revisión, etiquetado por señal. */
  public static final String REVIEW_FLAGGED_COUNTER = "llm.evaluator.review.flagged";

  /** Nombre del contador de motores elegidos, etiquetado por modo y motor. */
  public static final String ENGINE_COUNTER = "llm.evaluator.engine";

  /** Nombre del contador de reasignaciones de EVALUATOR que fallaron. */
  public static final String PROMOTION_FAILURE_COUNTER = "llm.evaluator.promotion.failures";

  /** Nombre del contador de evaluaciones que corrieron sin algún miembro del equipo. */
  public static final String TEAM_DEGRADED_COUNTER = "llm.evaluator.team.degraded";

  /** Nombre del contador de liberaciones fallidas. */
  public static final String RELEASE_FAILURES_COUNTER = "llm.evaluator.review.release.failures";
  /** Nombre del gauge de notas retenidas vencidas sin liberar. */
  public static final String RELEASE_OVERDUE_GAUGE = "llm.evaluator.review.overdue";
  /** Nombre del gauge de liberaciones que piden alarma. */
  public static final String RELEASE_ALARMED_GAUGE = "llm.evaluator.review.release.alarmed";

  /** Registro Micrometer efectivo; nunca nulo. */
  private final MeterRegistry meters;
  /** Histograma de latencia de evaluación. */
  private final Timer latencyTimer;
  /** Gauge de filas DEFERRED en la cola. */
  private final AtomicLong queueDeferred;
  /** Gauge de filas RUNNING en la cola. */
  private final AtomicLong queueRunning;
  /** Gauge de filas RETRY_EXHAUSTED en la cola. */
  private final AtomicLong queueExhausted;
  /** Gauge de notas retenidas vencidas sin liberar. */
  private final AtomicLong releaseOverdue;
  /** Gauge de notas que fallan al liberarse hace demasiado. */
  private final AtomicLong releaseAlarmed;

  /** @param metersParam registro Micrometer; {@code null} en tests sin actuator */
  public EvaluationMetrics(@Autowired(required = false) MeterRegistry metersParam) {
    this.meters = metersParam != null ? metersParam : new SimpleMeterRegistry();
    this.queueDeferred = new AtomicLong();
    this.queueRunning = new AtomicLong();
    this.queueExhausted = new AtomicLong();
    this.releaseOverdue = new AtomicLong();
    this.releaseAlarmed = new AtomicLong();
    this.latencyTimer =
        Timer.builder(SCORE_LATENCY)
            .description("Duracion de la transaccion de evaluacion de un intento")
            .publishPercentileHistogram()
            .register(this.meters);
    Gauge.builder(QUEUE_GAUGE, queueDeferred, AtomicLong::get)
        .tag("state", "DEFERRED")
        .register(this.meters);
    Gauge.builder(QUEUE_GAUGE, queueRunning, AtomicLong::get)
        .tag("state", "RUNNING")
        .register(this.meters);
    Gauge.builder(QUEUE_GAUGE, queueExhausted, AtomicLong::get)
        .tag("state", "RETRY_EXHAUSTED")
        .register(this.meters);
    Gauge.builder(RELEASE_OVERDUE_GAUGE, releaseOverdue, AtomicLong::get).register(this.meters);
    Gauge.builder(RELEASE_ALARMED_GAUGE, releaseAlarmed, AtomicLong::get).register(this.meters);
  }

  /** Registra un intento evaluado con éxito y su latencia.
   * @param start instante en que comenzó la evaluación */
  public void recordScored(Instant start) {
    meters.counter(ATTEMPTS_COUNTER, "result", "scored").increment();
    latencyTimer.record(Duration.between(start, Instant.now()));
  }

  /** Registra un intento evaluado cuya nota quedó retenida en revisión.
   * @param start instante en que comenzó la evaluación */
  public void recordUnderReview(Instant start) {
    meters.counter(ATTEMPTS_COUNTER, "result", "under_review").increment();
    latencyTimer.record(Duration.between(start, Instant.now()));
  }

  /** Registra un intento que terminó sin nota por falta de evidencia.
   * @param reason motivo publicado en `SCORE_NOT_EVALUATED` */
  public void recordNotEvaluated(String reason) {
    meters.counter(ATTEMPTS_COUNTER, "result", "not_evaluated").increment();
    meters.counter(NOT_EVALUATED_COUNTER, "reason", reason).increment();
  }

  /** Registra un diferimiento por motivo.
   * @param reason código de motivo del diferimiento */
  public void recordDeferred(String reason) {
    meters.counter(DEFERRED_COUNTER, "reason", reason).increment();
  }

  /** Cuenta turnos del alumno que el guardarraíl de entrada señaló. Es solo
   * informativa: no marca intentos ni mide manipulación (US #4993).
   * @param signal tipo de señal ({@code jailbreak} o {@code suspicious})
   * @param turns cantidad de turnos señalados en la transcripción */
  public void recordTranscriptSignals(String signal, int turns) {
    if (turns > 0) {
      meters.counter(TRANSCRIPT_SIGNALS_COUNTER, "signal", signal).increment(turns);
    }
  }

  /** Cuenta una respuesta del evaluador rechazada porque una justificación
   * reproducía contenido interno de la rúbrica (US #4993). */
  public void recordJustificationLeak() {
    meters.counter(JUSTIFICATION_LEAKS_COUNTER).increment();
  }

  /** Cuenta una evaluación que se publicó con la nota de A sola porque un
   * miembro del equipo (B o el árbitro) no estaba asignado o falló.
   * @param reason {@code EVALUATOR_B} o {@code EVALUATOR_ARBITER}, más la causa */
  public void recordTeamDegraded(String reason) {
    meters.counter(TEAM_DEGRADED_COUNTER, "reason", reason).increment();
  }

  /** Cuenta un intento en que se detectó un intento de influir en la nota
   * (US #5002). La tasa se calcula contra {@link #ATTEMPTS_COUNTER}.
   * @param signal nombre de la señal detectada */
  public void recordReviewFlag(String signal) {
    meters.counter(REVIEW_FLAGGED_COUNTER, "signal", signal).increment();
  }

  /** Cuenta el motor elegido para un intento y el modo de su curso.
   * @param mode modo de IA que informó Cursos
   * @param engine motor con el que se evalúa */
  public void recordEngine(CourseAiMode mode, EvaluationEngine engine) {
    meters
        .counter(
            ENGINE_COUNTER,
            "mode", mode.name().toLowerCase(Locale.ROOT),
            "engine", engine.name().toLowerCase(Locale.ROOT))
        .increment();
  }

  /** Cuenta una calibración institucional aprobada cuya reasignación global de
   * EVALUATOR falló. El deployment queda activo y verificado, pero el evaluador
   * de la plataforma no cambió. */
  public void recordPromotionFailure() {
    meters.counter(PROMOTION_FAILURE_COUNTER).increment();
  }

  /** Actualiza los gauges de cola con los conteos actuales.
   * @param countsByState mapa estado → cantidad de filas en ese estado */
  public void updateQueueCounts(Map<String, Long> countsByState) {
    queueDeferred.set(countsByState.getOrDefault("DEFERRED", 0L));
    queueRunning.set(countsByState.getOrDefault("RUNNING", 0L));
    queueExhausted.set(countsByState.getOrDefault("RETRY_EXHAUSTED", 0L));
  }

  /** Cuenta una liberación que falló; la duda sigue abierta. */
  public void recordReleaseFailure() {
    meters.counter(RELEASE_FAILURES_COUNTER).increment();
  }

  /** Actualiza los gauges de la liberación. Hay que alarmar con overdue
   * mayor que cero: Motor cierra el intento sin la nota de la IA.
   * @param overdue notas retenidas vencidas, todavía sin liberar
   * @param alarmed notas cuya liberación falló demasiadas veces */
  public void updateReleaseCounts(long overdue, long alarmed) {
    releaseOverdue.set(overdue);
    releaseAlarmed.set(alarmed);
  }
}
