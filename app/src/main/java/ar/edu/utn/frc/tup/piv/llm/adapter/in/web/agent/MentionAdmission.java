package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AgentGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionMetrics;
import java.util.Objects;

/** Controles de admisión de una mención antes del disyuntor y el servicio.
 * @param gatewayAuthorization rol contra el Gateway (#4060), o {@code null}
 * @param enablement habilitación por curso (#4050), o {@code null}
 * @param metrics métricas de menciones (#4051, #4058) */
public record MentionAdmission(
    AgentGatewayAuthorization gatewayAuthorization,
    AgentEnablementService enablement,
    AgentMentionMetrics metrics) {
  /** Sin registro de métricas: cuenta en un registro nulo. */
  public MentionAdmission {
    metrics = Objects.requireNonNullElseGet(metrics, AgentMentionMetrics::new);
  }

  /** @return admisión sin contraste de identidad, sin habilitación por curso
   *     y sin métricas (constructores de prueba) */
  public static MentionAdmission none() {
    return new MentionAdmission(null, null, null);
  }
}
