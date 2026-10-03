package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Aplica y verifica las políticas de cuota diaria y tope por desafío. */
@Component
public class TutorQuotaPolicy {

  /** Registro y control de cuotas diarias por alumno. */
  private final QuotaRegistry registry;
  /** Tope máximo de mensajes de tutor por desafío por alumno. */
  private final int challengeLimit;
  /** Habilitación de la cuota diaria del tutor. */
  private final boolean quotaEnabled;

  /** @param quotaRegistryParam registro de cuotas diarias
   * @param maxMessagesPerChallengeParam tope por desafío
   * @param quotaEnabledParam bandera de habilitación */
  @Autowired
  public TutorQuotaPolicy(
      @Autowired(required = false) QuotaRegistry quotaRegistryParam,
      @Value("${llm.tutor.max-messages-per-challenge:15}") int maxMessagesPerChallengeParam,
      @Value("${llm.tutor.quota-enabled:true}") boolean quotaEnabledParam) {
    this.registry = quotaRegistryParam != null ? quotaRegistryParam : new QuotaRegistry();
    this.challengeLimit = maxMessagesPerChallengeParam;
    this.quotaEnabled = quotaEnabledParam;
  }

  /** @param learnerId alumno solicitante
   * @param courseCohortId cohorte del curso
   * @param challengeId desafío en curso
   * @param conversations repositorio de conversaciones
   * @param messages repositorio de mensajes
   * @param metrics métricas del tutor */
  public void enforce(
      UUID learnerId,
      UUID courseCohortId,
      UUID challengeId,
      ConversationRepository conversations,
      MessageRepository messages,
      TutorMetrics metrics) {
    if (challengeLimit > 0 && challengeId != null && learnerId != null) {
      long challengeStudentMessages =
          messages.countValidStudentMessagesForChallenge(
              learnerId, courseCohortId, challengeId, conversations);
      if (challengeStudentMessages >= challengeLimit) {
        if (metrics != null) {
          metrics.recordOutcome(TutorMetrics.Outcome.RATE_LIMITED);
        }
        throw new QuotaExceededException(
            QuotaRegistry.FUNCTION_TUTOR,
            0,
            "Alcanzaste el tope de "
                + challengeLimit
                + " consultas al tutor para este desafío.");
      }
    }

    if (quotaEnabled && learnerId != null) {
      try {
        registry.consume(QuotaRegistry.FUNCTION_TUTOR, learnerId.toString());
      } catch (QuotaExceededException exception) {
        if (metrics != null) {
          metrics.recordOutcome(TutorMetrics.Outcome.RATE_LIMITED);
        }
        throw exception;
      }
    }
  }

  /** @return registro de cuotas diarias por alumno */
  public QuotaRegistry quotaRegistry() {
    return registry;
  }

  /** @return tope máximo de mensajes de tutor por desafío */
  public int maxMessagesPerChallenge() {
    return challengeLimit;
  }

  /** @return si la cuota diaria está habilitada */
  public boolean isQuotaEnabled() {
    return quotaEnabled;
  }
}
