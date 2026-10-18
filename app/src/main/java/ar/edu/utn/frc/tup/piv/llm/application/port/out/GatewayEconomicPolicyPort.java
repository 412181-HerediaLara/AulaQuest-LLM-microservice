package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import java.util.Optional;

/** Política explícita, sin implementación productiva ni tarifa por defecto. */
@FunctionalInterface
public interface GatewayEconomicPolicyPort {
  /** @param request contexto autenticado de la invocación principal
   * @return comando aprobado, o vacío si esta política no aplica */
  Optional<LogicalOperation> resolve(LogicalInvocationRequest request);
}
