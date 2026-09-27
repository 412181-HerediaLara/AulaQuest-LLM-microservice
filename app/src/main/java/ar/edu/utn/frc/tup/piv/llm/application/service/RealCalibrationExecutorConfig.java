package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.service.RealCalibrationExecutor.ProviderAccess;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma {@link ProviderAccess} a partir del gateway y el registro de proveedores. */
@Configuration
public class RealCalibrationExecutorConfig {

  /** @param gateway gateway interno de invocación al proveedor
   * @param registry registro de proveedores
   * @return el gateway y el registro agrupados en {@code ProviderAccess} */
  @Bean
  public ProviderAccess providerAccess(ProviderInvocationGateway gateway, ProviderRegistry registry) {
    return new ProviderAccess(gateway, registry);
  }
}
