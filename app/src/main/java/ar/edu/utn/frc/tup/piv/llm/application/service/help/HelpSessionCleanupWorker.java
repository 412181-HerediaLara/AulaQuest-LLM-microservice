package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatSessionRepositoryPort;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Worker de limpieza de sesiones. */
@Component
public class HelpSessionCleanupWorker {

  /** Logger. */
  private static final Logger LOG = LoggerFactory.getLogger(HelpSessionCleanupWorker.class);

  /** Repositorio de sesiones. */
  private final HelpChatSessionRepositoryPort sessionRepository;

  /** Constructor.
   * @param sessionRepositoryParam repositorio de sesiones
   */
  public HelpSessionCleanupWorker(HelpChatSessionRepositoryPort sessionRepositoryParam) {
    this.sessionRepository = sessionRepositoryParam;
  }

  /** Limpia sesiones vencidas.
   * @return cantidad depurada
   */
  @Scheduled(
      fixedDelayString = "${llm.help.chat.cleanup-interval-ms:600000}",
      initialDelayString = "${llm.help.chat.cleanup-initial-delay-ms:60000}")
  public int purgeExpiredSessions() {
    Instant now = Instant.now();
    int purged = sessionRepository.deleteExpired(now);
    if (purged > 0) {
      LOG.info("Sesiones vencidas depuradas: {}", purged);
    }
    return purged;
  }
}
