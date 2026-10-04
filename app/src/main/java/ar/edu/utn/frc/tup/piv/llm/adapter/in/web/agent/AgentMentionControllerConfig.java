package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AgentGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma los controles de admisión de {@link AgentMentionController}. */
@Configuration
public class AgentMentionControllerConfig {

  /** @param gatewayAuthorization rol contra la identidad del Gateway
   * @param enablement habilitación del agente por curso
   * @param metrics métricas de menciones
   * @return los controles agrupados en {@code MentionAdmission} */
  @Bean
  public MentionAdmission mentionAdmission(
      AgentGatewayAuthorization gatewayAuthorization,
      AgentEnablementService enablement,
      AgentMentionMetrics metrics) {
    return new MentionAdmission(gatewayAuthorization, enablement, metrics);
  }
}
