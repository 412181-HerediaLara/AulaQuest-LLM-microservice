package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationDoubtReleaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Cada liberación es una transacción propia con su manejo de errores: una
// duda que falla siempre no frena a las demás. La que falla se registra, se
// aparta con backoff exponencial (en memoria) y se sigue reintentando; tras
// release-max-failures fallas seguidas se marca para alarma. Además, si hay
// notas vencidas sin liberar pasada la gracia, se registra un error y se
// publica la métrica: Motor cierra el intento sin la nota de la IA.
/** Libera las notas retenidas vencidas (R3), con la nota de la IA sin revisar. */
@Component
public class EvaluationDoubtReleaseWorker {
  /** Logger del worker. */
  private static final Logger LOG = LoggerFactory.getLogger(EvaluationDoubtReleaseWorker.class);

  /** Liberación de una nota retenida. */
  private final EvaluationDoubtReleaseService releases;
  /** Métricas del evaluador. */
  private final EvaluationMetrics metrics;
  /** Reloj del backoff y del corte de lo vencido. */
  private final Clock clock;
  /** Dudas que fallan, con su espera. */
  private final ReleaseBackoff backoff;
  /** Cuántas dudas se listan por vez. */
  private final int batchSize;
  /** Cuánto puede pasar de vencida una nota sin liberar antes de alarmar. */
  private final Duration overdueGrace;

  /** @param releasesParam liberación de una nota retenida
   * @param metricsParam métricas del evaluador
   * @param clockParam reloj
   * @param settingsParam lote, backoff, fallas para alarmar y gracia de lo vencido */
  public EvaluationDoubtReleaseWorker(
      EvaluationDoubtReleaseService releasesParam,
      EvaluationMetrics metricsParam,
      Clock clockParam,
      ReleaseSettings settingsParam) {
    this.releases = releasesParam;
    this.metrics = metricsParam;
    this.clock = clockParam;
    this.batchSize = settingsParam.batchSize();
    this.overdueGrace = settingsParam.overdueGrace();
    this.backoff = new ReleaseBackoff(
        settingsParam.backoffBase(), settingsParam.backoffMax(), settingsParam.maxFailures());
  }

  /** Libera las notas vencidas, cada una por su cuenta. Nunca lanza: la
   * falla de una duda no corta la pasada ni la de las otras. */
  @Scheduled(fixedDelayString = "${llm.evaluation.review.release-delay-ms:30000}")
  public void releaseDue() {
    Instant now = clock.instant();
    Set<UUID> seen = new HashSet<>(backoff.waiting(now));
    Set<UUID> visited = new HashSet<>();
    try {
      List<UUID> batch = releases.dueAttempts(seen, batchSize);
      while (!batch.isEmpty()) {
        for (UUID attemptId : batch) {
          visited.add(attemptId);
          seen.add(attemptId);
          releaseOne(attemptId);
        }
        batch = releases.dueAttempts(seen, batchSize);
      }
      backoff.forgetResolved(now, visited);
    } catch (RuntimeException listing) {
      LOG.error("No se pudieron listar las notas vencidas; se reintenta [error={}]",
          listing.getClass().getSimpleName());
      LOG.debug("Detalle del fallo al listar las notas retenidas vencidas", listing);
    }
    reportOverdue(now);
  }

  private void releaseOne(UUID attemptId) {
    try {
      releases.releaseDue(attemptId);
      backoff.succeeded(attemptId);
    } catch (RuntimeException failure) {
      int failures = backoff.failed(attemptId, clock.instant());
      metrics.recordReleaseFailure();
      if (backoff.isAlarmed(failures)) {
        LOG.error("La nota retenida no se puede liberar: requiere atención "
            + "[attempt={}, fallas={}, error={}]", attemptId, failures, failure.getClass().getSimpleName());
      } else {
        LOG.warn("No se pudo liberar una nota retenida; se reintenta con backoff "
            + "[attempt={}, fallas={}, error={}]", attemptId, failures, failure.getClass().getSimpleName());
      }
      LOG.debug("Detalle del fallo al liberar una nota retenida", failure);
    }
  }

  // Lo vencido que sigue sin liberarse pasada la gracia.
  private void reportOverdue(Instant now) {
    long alarmed = backoff.alarmedCount();
    try {
      long overdue = releases.overdueCount(now.minus(overdueGrace));
      metrics.updateReleaseCounts(overdue, alarmed);
      if (overdue > 0) {
        LOG.error("Hay {} notas retenidas vencidas hace más de {} sin liberar "
            + "[fallando={}]: Motor cierra sin la nota de la IA", overdue, overdueGrace, alarmed);
      }
    } catch (RuntimeException counting) {
      metrics.updateReleaseCounts(-1, alarmed);
      LOG.error("No se pudieron contar las notas vencidas [error={}]",
          counting.getClass().getSimpleName());
    }
  }
}
