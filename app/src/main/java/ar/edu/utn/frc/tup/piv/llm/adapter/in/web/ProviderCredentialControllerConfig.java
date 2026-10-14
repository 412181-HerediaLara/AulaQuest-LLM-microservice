package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma el {@link ProviderCredentialController.ProviderStack} inyectable del
 * controlador. */
@Configuration
public class ProviderCredentialControllerConfig {

  /** @param repository credenciales y modelos desplegados por proveedor.
   * @param credentials alta de credenciales con la key en el Vault.
   * @param registry catálogo de adaptadores de proveedor instalados.
   * @param gateway invocación de modelos de proveedor.
   * @param admin usos, modelos y baja de proveedores.
   * @return el stack agrupado en {@code ProviderStack} */
  @Bean
  public ProviderCredentialController.ProviderStack providerStack(
      ProviderCredentialRepository repository,
      ProviderCredentialService credentials,
      ProviderRegistry registry,
      ProviderInvocationGateway gateway,
      ProviderCredentialAdminService admin) {
    return new ProviderCredentialController.ProviderStack(repository, credentials, registry, gateway, admin);
  }
}
