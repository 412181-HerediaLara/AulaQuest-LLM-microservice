package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Arma el {@link ProviderCredentialController.ProviderStack} inyectable del
 * controlador. */
@Configuration
public class ProviderCredentialControllerConfig {

  /** @param repository credenciales y modelos desplegados por proveedor.
   * @param crypto cifrado de secretos de credenciales.
   * @param registry catálogo de adaptadores de proveedor instalados.
   * @param gateway invocación de modelos de proveedor.
   * @return el stack agrupado en {@code ProviderStack} */
  @Bean
  public ProviderCredentialController.ProviderStack providerStack(
      ProviderCredentialRepository repository,
      EncryptedSecretService crypto,
      ProviderRegistry registry,
      ProviderInvocationGateway gateway) {
    return new ProviderCredentialController.ProviderStack(repository, crypto, registry, gateway);
  }
}
