package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagQueryGuardrail;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.MultidomainBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.agent.AgentSelfMentionSanitizer;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma los records de parámetros agrupados de {@link AgentMentionService} a
 * partir de sus beans componentes. */
@Configuration
public class AgentMentionServiceConfig {
  /** Registro de diagnóstico. */
  private static final Logger LOG = LoggerFactory.getLogger(AgentMentionServiceConfig.class);

  /** @param selfMentionSanitizer sanitiza auto-menciones al @agente
   * @param ragQueryGuardrail valida la consulta antes de llegar al RAG/LLM
   * @return los guardarraíles agrupados en {@code Guardrails} */
  @Bean
  public AgentMentionService.Guardrails agentMentionGuardrails(
      AgentSelfMentionSanitizer selfMentionSanitizer, RagQueryGuardrail ragQueryGuardrail) {
    return new AgentMentionService.Guardrails(selfMentionSanitizer, ragQueryGuardrail);
  }

  /** Sin filtro busca en todo el material (salida sin scopes de secciones).
   * @param ragQueryService recuperación aislada por cohorte
   * @param ragContext contexto con la SupportPolicy compartida (#4044)
   * @param publicMaterial documentos citables en público (secciones abiertas)
   * @param publicMaterialFilter si se cita solo material de secciones abiertas
   * @return la recuperación agrupada en {@code Retrieval} */
  @Bean
  public AgentMentionService.Retrieval agentMentionRetrieval(
      RagQueryService ragQueryService, TutorRagContextPort ragContext, PublicMaterialService publicMaterial,
      @Value("${llm.agent.public-material-filter:true}") boolean publicMaterialFilter) {
    if (!publicMaterialFilter) {
      LOG.warn("llm.agent.public-material-filter=false: el agente cita todo el material del curso,"
          + " también el de secciones restringidas u ocultas");
      return new AgentMentionService.Retrieval(ragQueryService, ragContext);
    }
    return new AgentMentionService.Retrieval(ragQueryService, ragContext, publicMaterial);
  }

  /** @param auditRepository bitácora de auditoría, o null
   * @param metrics métricas
   * @param mentionLog registro de menciones
   * @param finance identidad monetaria */
  public record TrackingResources(AuditLoggingPort auditRepository, AgentMentionMetrics metrics,
      AgentMentionLogPort mentionLog, ProtectedMentionExecutor finance) { }

  /** @param auditRepository bitácora opcional
   * @param metrics métricas
   * @param mentionLog registro de menciones
   * @param finance identidad monetaria
   * @return puertos de seguimiento */
  @Bean
  public TrackingResources agentTrackingResources(@Autowired(required = false) AuditLoggingPort auditRepository,
      AgentMentionMetrics metrics, AgentMentionLogPort mentionLog, ProtectedMentionExecutor finance) {
    return new TrackingResources(auditRepository, metrics, mentionLog, finance);
  }

  /** @param budget cobro de créditos del alumno
   * @param policy política del chat
   * @param allowance interacciones del cuaderno por curso, alumno y período
   * @return lo que cobra y cuenta el chat 1 a 1 */
  @Bean
  public ChatEconomy agentChatEconomy(MultidomainBudgetGate budget, AgentChatPolicy policy,
      AgentChatAllowance allowance) {
    return new ChatEconomy(budget, policy, allowance);
  }

  /** @param budget cobro de créditos del alumno
   * @param policy política del chat
   * @param allowance interacciones por curso, alumno y período */
  public record ChatEconomy(MultidomainBudgetGate budget, AgentChatPolicy policy, AgentChatAllowance allowance) { }

  /** @param tracking cuota diaria y métricas del agente
   * @param economy cobro, política e interacciones del chat
   * @param ragQueryGuardrail validación de la pregunta
   * @param clock reloj del servicio
   * @return límites del chat 1 a 1 del agente */
  @Bean
  public AgentChatService.Limits agentChatLimits(AgentMentionService.UsageTracking tracking, ChatEconomy economy,
      RagQueryGuardrail ragQueryGuardrail, Clock clock) {
    return new AgentChatService.Limits(economy.allowance(), economy.budget(), ragQueryGuardrail, tracking.metrics(),
        clock, economy.policy());
  }

  /** @param quotaRegistry control de cuotas diarias por alumno y función
   * @param resources persistencia y observabilidad
   * @param inFlightWaitMs espera por el mismo mensaje en proceso
   * @return seguimiento de menciones */
  @Bean
  public AgentMentionService.UsageTracking agentMentionUsageTracking(
      QuotaRegistry quotaRegistry, TrackingResources resources,
      @Value("${llm.agent.mentions.in-flight-wait-ms:2500}") long inFlightWaitMs) {
    return new AgentMentionService.UsageTracking(quotaRegistry, resources.auditRepository(), resources.metrics(),
        resources.mentionLog(), Duration.ofMillis(inFlightWaitMs), resources.finance());
  }
}
