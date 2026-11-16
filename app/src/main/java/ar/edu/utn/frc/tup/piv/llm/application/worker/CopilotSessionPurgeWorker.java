package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CopilotSessionStore;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Borra las sesiones del copiloto vencidas (30 días desde su último cambio).
 * Sus turnos caen por cascada. Corre con el mismo patrón que la purga de
 * trabajos del asistente: una tarea cron configurable, sin tocar datos de otra
 * organización (la fila vencida se borra por su propia fecha, no por una
 * organización).
 */
@Component
public class CopilotSessionPurgeWorker {

  /** Logger del worker. */
  private static final Logger LOG = LoggerFactory.getLogger(CopilotSessionPurgeWorker.class);

  /** Sesiones y turnos del copiloto. */
  private final CopilotSessionStore store;

  /** @param storeParam sesiones y turnos del copiloto */
  public CopilotSessionPurgeWorker(CopilotSessionStore storeParam) {
    this.store = storeParam;
  }

  /**
   * Borra las sesiones vencidas.
   *
   * @return cuántas sesiones se borraron
   */
  @Scheduled(cron = "${llm.calibration.copilot.purge-cron:0 20 4 * * *}")
  public int purge() {
    int purged = store.purgeExpired(Instant.now());
    if (purged > 0) {
      LOG.info("Sesiones del copiloto de calibración vencidas purgadas: {}", purged);
    }
    return purged;
  }
}
