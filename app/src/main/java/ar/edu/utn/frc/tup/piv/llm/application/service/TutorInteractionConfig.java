package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorInteractionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayLogicalInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.IndividualBudgetInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.MessageRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma los records de parámetros agrupados de {@link TutorInteractionService}
 * a partir de sus beans. */
@Configuration
public class TutorInteractionConfig {

  /** @param conversations repositorio de conversaciones
   * @param messages repositorio de mensajes
   * @return los repositorios agrupados en {@code ConversationStore} */
  @Bean
  public TutorInteractionService.ConversationStore tutorConversationStore(
      ConversationRepository conversations, MessageRepository messages) {
    return new TutorInteractionService.ConversationStore(conversations, messages);
  }

  /** @param quota política de cuotas y tope por desafío
   * @param classifier clasificador de intención del mensaje
   * @param material búsqueda de material del curso
   * @param rules tutor sin IA para cuando el modelo no responde
   * @param logical conexión económica opt-in del Gateway
   * @param individual presupuesto por consumo
   * @return lo que se resuelve antes del modelo, agrupado */
  @Bean
  public TutorInteractionService.Guards tutorGuards(
      TutorQuotaPolicy quota,
      TutorIntentClassifier classifier,
      TutorMaterialLookup material,
      TutorRulesFallback rules,
      GatewayLogicalInvocation logical,
      IndividualBudgetInvocation individual) {
    return new TutorInteractionService.Guards(quota, classifier, material, rules, logical, individual);
  }

  /** @param idempotency repositorio de idempotencia
   * @param audit registro de auditoría
   * @param mapper mapper Jackson para el payload idempotente
   * @return idempotencia, auditoría y mapper agrupados */
  @Bean
  public TutorInteractionService.Bookkeeping tutorBookkeeping(
      VerificationIdempotencyPort idempotency,
      TutorInteractionAuditPort audit,
      ObjectMapper mapper) {
    return new TutorInteractionService.Bookkeeping(idempotency, audit, mapper);
  }
}
