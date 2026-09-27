package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import org.springframework.stereotype.Component;

/** Runtime port implementation delegated to the provider Strategy registry. */
@Component
public class LangChain4jModelAdapter implements ModelInvocationPort {
  /** Tokens de salida máximos por defecto para invocaciones de runtime. */
  private static final int DEFAULT_MAX_OUTPUT_TOKENS = 512;

  /** Modelos desplegados y sus credenciales. */
  private final ProviderCredentialRepository deployments;

  /** Modelo asignado a cada función del gateway. */
  private final FunctionModelConfigRepository configs;

  /** Invoca al proveedor seleccionado. */
  private final ProviderInvocationGateway gateway;

  /** @param deploymentsParam repositorio de modelos desplegados y credenciales.
   * @param configsParam repositorio de asignaciones de modelo por función.
   * @param gatewayParam gateway de invocación de proveedores. */
  public LangChain4jModelAdapter(
      ProviderCredentialRepository deploymentsParam,
      FunctionModelConfigRepository configsParam,
      ProviderInvocationGateway gatewayParam) {
    this.deployments = deploymentsParam;
    this.configs = configsParam;
    this.gateway = gatewayParam;
  }

  /** Resuelve el modelo asignado a la función pedida y lo invoca con el prompt
   * del sistema y del usuario concatenados.
   * @param request función, prompts y timeout de la invocación.
   * @return el resultado de la invocación.
   * @throws IllegalStateException si la función no tiene modelo habilitado */
  @Override
  public ModelInvocationResult invoke(ModelInvocationRequest request) {
    var config =
        configs
            .find(request.function())
            .filter(FunctionModelConfigRepository.Config::enabled)
            .orElseThrow(() -> new IllegalStateException("La función no tiene modelo habilitado"));
    var deployment =
        deployments
            .forId(config.modelDeploymentId())
            .orElseThrow(
                () -> new IllegalStateException("El deployment asignado no está disponible"));
    var credential =
        deployments
            .get(deployment.credentialId())
            .filter(value -> "ACTIVE".equals(value.state()))
            .orElseThrow(
                () -> new IllegalStateException("La credencial del deployment no está activa"));
    var reply =
        gateway.invoke(
            credential,
            deployment.modelId(),
            request.systemPrompt() + "\n\n" + request.userPrompt(),
            new InferenceSettings(
                "runtime-v2", null, null, null, null, false, DEFAULT_MAX_OUTPUT_TOKENS),
            request.timeout());
    return new ModelInvocationResult(reply.text(), deployment.providerKey(), deployment.modelId());
  }

  /** @return "deployment-selected": el proveedor real se resuelve por función */
  @Override
  public String provider() {
    return "deployment-selected";
  }

  /** @return "deployment-selected": el modelo real se resuelve por función */
  @Override
  public String model() {
    return "deployment-selected";
  }
}
