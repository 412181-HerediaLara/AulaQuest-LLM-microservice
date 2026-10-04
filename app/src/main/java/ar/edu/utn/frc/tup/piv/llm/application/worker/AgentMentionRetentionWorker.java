package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Retención de {@code llm.agent_mentions} (LLM-S18-H01, #4049): borra por
 * lotes las menciones con más de {@code llm.agent.mentions.retention-days}.
 * Borrado definitivo: es texto de alumnos y no se necesita después del plazo. */
@Component
public class AgentMentionRetentionWorker {
  /** Logger de esta clase. */
  private static final Logger LOG = LoggerFactory.getLogger(AgentMentionRetentionWorker.class);
  /** Filas borradas por sentencia. */
  static final int BATCH_SIZE = 1000;

  /** Registro de menciones. */
  private final AgentMentionLogPort mentions;
  /** Reloj del que sale el corte. */
  private final Clock clock;
  /** Plazo de retención. */
  private final Duration retention;

  /** @param mentionsParam registro de menciones
   * @param clockParam reloj del que sale el corte
   * @param retentionDays días de retención (mínimo 1) */
  public AgentMentionRetentionWorker(
      AgentMentionLogPort mentionsParam,
      Clock clockParam,
      @Value("${llm.agent.mentions.retention-days:30}") int retentionDays) {
    this.mentions = mentionsParam;
    this.clock = clockParam;
    this.retention = Duration.ofDays(Math.max(1, retentionDays));
  }

  /** Borra las menciones vencidas, lote por lote, hasta que no quede ninguna.
   * @return filas borradas en total */
  @Scheduled(cron = "${llm.agent.mentions.retention-cron:0 15 3 * * *}")
  public int purgeExpired() {
    OffsetDateTime cutoff = OffsetDateTime.now(clock).minus(retention);
    int total = 0;
    int deleted;
    do {
      deleted = mentions.purgeOlderThan(cutoff, BATCH_SIZE);
      total += deleted;
    } while (deleted == BATCH_SIZE);
    if (total > 0) {
      LOG.info("Retención de menciones al agente: {} filas anteriores a {} borradas.", total, cutoff);
    }
    return total;
  }
}
