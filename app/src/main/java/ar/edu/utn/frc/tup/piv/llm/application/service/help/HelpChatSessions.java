package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatMessageRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpChatSessionRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatMessage;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSession;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpChatSessionNotFoundException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ciclo de vida de las sesiones del chat: abrir, cargar, renovar, cerrar.
 */
@Component
public class HelpChatSessions {

  /** Logger. */
  private static final Logger LOG = LoggerFactory.getLogger(HelpChatSessions.class);

  /** Repositorio de sesiones. */
  private final HelpChatSessionRepositoryPort sessionRepository;

  /** Repositorio de mensajes. */
  private final HelpChatMessageRepositoryPort messageRepository;

  /** TTL de inactividad. */
  private final int sessionTtlMinutes;

  /**
   * @param sessionRepositoryParam repositorio de sesiones
   * @param messageRepositoryParam repositorio de mensajes
   * @param sessionTtlMinutesParam TTL de inactividad en minutos
   */
  public HelpChatSessions(
      HelpChatSessionRepositoryPort sessionRepositoryParam,
      HelpChatMessageRepositoryPort messageRepositoryParam,
      @Value("${llm.help.chat.session-ttl-minutes:30}") int sessionTtlMinutesParam) {
    this.sessionRepository = sessionRepositoryParam;
    this.messageRepository = messageRepositoryParam;
    this.sessionTtlMinutes = sessionTtlMinutesParam;
  }

  /**
   * Guarda el turno: lo que escribió la persona y lo que respondió el asistente.
   *
   * @param sessionId sesión
   * @param userText mensaje de la persona
   * @param reply respuesta del asistente
   */
  void saveTurn(UUID sessionId, String userText, String reply) {
    messageRepository.save(HelpChatMessage.user(sessionId, userText));
    messageRepository.save(HelpChatMessage.assistant(sessionId, reply));
  }

  /**
   * Guarda el turno y el estado de la sesión en una transacción.
   * @param sessionId sesión
   * @param now instante actual
   * @param turn turno a guardar
   */
  @Transactional
  void recordTurn(UUID sessionId, Instant now, HelpChatTurn turn) {
    saveTurn(sessionId, turn.userText(), turn.reply());
    record(sessionId, now, turn.featureNumber(), turn.options(), turn.continuation());
  }

  /**
   * @param caller organización, usuario y audiencia
   * @param now instante actual
   * @return sesión nueva, ya guardada
   */
  HelpChatSession open(HelpChatCaller caller, Instant now) {
    HelpChatSession session = new HelpChatSession(
        UUID.randomUUID(), caller.organizationId(), caller.userId(), caller.audience(),
        now, now, now.plus(Duration.ofMinutes(sessionTtlMinutes)), null, null, null);
    sessionRepository.save(session);
    return session;
  }

  /**
   * @param sessionId sesión pedida
   * @param caller organización, usuario y audiencia
   * @param now instante actual
   * @return la sesión, si es del llamador y no venció
   */
  HelpChatSession load(UUID sessionId, HelpChatCaller caller, Instant now) {
    HelpChatSession session = sessionRepository
        .findByIdAndOrganizationAndUser(sessionId, caller.organizationId(), caller.userId())
        .orElseThrow(() -> new HelpChatSessionNotFoundException(sessionId));
    if (session.audience() != caller.audience()) {
      throw new HelpChatSessionNotFoundException(sessionId);
    }
    if (session.isExpired(now)) {
      sessionRepository.deleteByIdAndOrganizationAndUser(sessionId, caller.organizationId(), caller.userId());
      throw new HelpChatSessionNotFoundException("La sesión ha expirado: " + sessionId);
    }
    return session;
  }

  /**
   * @param sessionId sesión
   * @param now instante actual
   * @param featureNumber funcionalidad a recordar (null conserva la anterior)
   * @param options funcionalidades ofrecidas, o null
   * @param continuation resto de una respuesta larga, o null
   */
  void record(UUID sessionId, Instant now, String featureNumber, String options, String continuation) {
    sessionRepository.updateActivity(
        sessionId, now, now.plus(Duration.ofMinutes(sessionTtlMinutes)), featureNumber);
    sessionRepository.updatePending(sessionId, options, continuation);
  }

  /**
   * @param sessionId sesión a cerrar
   * @param organizationId organización del llamador
   * @param userId usuario autenticado
   */
  void close(UUID sessionId, UUID organizationId, UUID userId) {
    int deleted = sessionRepository.deleteByIdAndOrganizationAndUser(sessionId, organizationId, userId);
    if (deleted == 0) {
      throw new HelpChatSessionNotFoundException(sessionId);
    }
    LOG.info("Sesión cerrada [sessionId={}]", sessionId);
  }
}
