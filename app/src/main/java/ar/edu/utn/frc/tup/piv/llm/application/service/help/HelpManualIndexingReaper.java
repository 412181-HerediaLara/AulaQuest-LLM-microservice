package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Marca como FAILED los manuales que quedaron en INDEXING (ej. el servicio
 * cayó a mitad de una carga). Tarea de sistema: actúa por antigüedad sobre
 * el catálogo, sin datos de ninguna organización.
 */
@Component
public class HelpManualIndexingReaper {

  /** Logger. */
  private static final Logger LOG = LoggerFactory.getLogger(HelpManualIndexingReaper.class);

  /** Minutos por defecto para dar por abandonada una indexación. */
  private static final int DEFAULT_TIMEOUT_MINUTES = 15;

  /** Motivo registrado en el manual. */
  private static final String REASON = "La indexación no terminó (reinicio o demora excesiva)";

  /** Repositorio de manuales. */
  private final HelpManualRepositoryPort manualRepository;

  /** Antigüedad en minutos. */
  @Value("${llm.help.manuals.indexing-timeout-minutes:15}")
  private int timeoutMinutes = DEFAULT_TIMEOUT_MINUTES;

  /**
   * @param manualRepositoryParam repositorio de manuales
   */
  public HelpManualIndexingReaper(HelpManualRepositoryPort manualRepositoryParam) {
    this.manualRepository = manualRepositoryParam;
  }

  /**
   * Falla las indexaciones abandonadas.
   *
   * @return cantidad de manuales marcados
   */
  @Scheduled(
      fixedDelayString = "${llm.help.manuals.reaper-interval-ms:300000}",
      initialDelayString = "${llm.help.manuals.reaper-initial-delay-ms:120000}")
  public int failAbandonedIndexing() {
    int failed = manualRepository.failStaleIndexing(Instant.now().minus(Duration.ofMinutes(timeoutMinutes)), REASON);
    if (failed > 0) {
      LOG.warn("Manuales con indexación abandonada marcados como FAILED: {}", failed);
    }
    return failed;
  }
}
