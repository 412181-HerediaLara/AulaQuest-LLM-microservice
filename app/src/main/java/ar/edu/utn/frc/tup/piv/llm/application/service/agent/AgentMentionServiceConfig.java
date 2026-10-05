package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma los records de parámetros agrupados de {@link AgentMentionService} a
 * partir de sus beans componentes. */
@Configuration
public class AgentMentionServiceConfig {

  /** @param selfMentionSanitizer sanitiza auto-menciones al @agente
   * @param ragQueryGuardrail valida la consulta antes de llegar al RAG/LLM
   * @return los guardarraíles agrupados en {@code Guardrails} */
  @Bean
  public AgentMentionService.Guardrails agentMentionGuardrails(
      AgentSelfMentionSanitizer selfMentionSanitizer, RagQueryGuardrail ragQueryGuardrail) {
    return new AgentMentionService.Guardrails(selfMentionSanitizer, ragQueryGuardrail);
  }

  /** @param ragQueryService recuperación aislada por cohorte
   * @param ragContext contexto con la SupportPolicy compartida (#4044)
   * @return la recuperación agrupada en {@code Retrieval} */
  @Bean
  public AgentMentionService.Retrieval agentMentionRetrieval(
      RagQueryService ragQueryService, TutorRagContextPort ragContext) {
    return new AgentMentionService.Retrieval(ragQueryService, ragContext);
  }

  /** @param quotaRegistry control de cuotas diarias por alumno y función
   * @param auditRepository repositorio de auditoría, o {@code null}
   * @param metrics métricas de resultado de las menciones (#4051)
   * @param mentionLog registro persistente de menciones (#4049)
   * @param inFlightWaitMs espera por el mismo mensaje en proceso (#6686)
   * @return cuotas, auditoría, métricas y registro en {@code UsageTracking} */
  @Bean
  public AgentMentionService.UsageTracking agentMentionUsageTracking(
      QuotaRegistry quotaRegistry,
      @Autowired(required = false) AuditRepository auditRepository,
      AgentMentionMetrics metrics,
      AgentMentionLogPort mentionLog,
      @Value("${llm.agent.mentions.in-flight-wait-ms:2500}") long inFlightWaitMs) {
    return new AgentMentionService.UsageTracking(
        quotaRegistry, auditRepository, metrics, mentionLog, Duration.ofMillis(inFlightWaitMs));
  }
}
