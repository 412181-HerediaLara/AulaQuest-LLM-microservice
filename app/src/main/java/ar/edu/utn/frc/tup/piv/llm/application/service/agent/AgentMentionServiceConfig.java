package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import org.springframework.beans.factory.annotation.Autowired;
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

  /** @param quotaRegistry control de cuotas diarias por alumno y función
   * @param auditRepository repositorio de auditoría, o {@code null} si no
   *     está disponible en el contexto
   * @param metrics métricas de resultado de las menciones (#4051)
   * @return cuotas, auditoría y métricas agrupadas en {@code UsageTracking} */
  @Bean
  public AgentMentionService.UsageTracking agentMentionUsageTracking(
      QuotaRegistry quotaRegistry,
      @Autowired(required = false) AuditRepository auditRepository,
      AgentMentionMetrics metrics) {
    return new AgentMentionService.UsageTracking(quotaRegistry, auditRepository, metrics);
  }
}
