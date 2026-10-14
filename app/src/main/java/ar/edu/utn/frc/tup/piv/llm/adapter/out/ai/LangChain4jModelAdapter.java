package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InvocationDeadlineExceededException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** Implementación del puerto runtime delegada al registro Strategy de proveedores. */
@Component
public class LangChain4jModelAdapter implements ModelInvocationPort {
  /** Tokens de salida máximos por defecto para invocaciones de runtime. */
  private static final int DEFAULT_MAX_OUTPUT_TOKENS = 512;

  /** Modelos desplegados y sus credenciales. */
  private final ProviderCredentialRepository deployments;

  /** Invoca al proveedor seleccionado. */
  private final ProviderInvocationGateway gateway;

  /** @param deploymentsParam repositorio de modelos desplegados y credenciales.
   * @param gatewayParam gateway de invocación de proveedores. */
  public LangChain4jModelAdapter(
      ProviderCredentialRepository deploymentsParam,
      ProviderInvocationGateway gatewayParam) {
    this.deployments = deploymentsParam;
    this.gateway = gatewayParam;
  }

  /** Invoca el deployment que ya resolvió la capa de aplicación.
   * @param invocation solicitud neutral con el deployment resuelto.
   * @return el resultado de la invocación.
   * @throws IllegalStateException si faltan el deployment o su credencial */
  @Override
  public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
    var request = invocation.request();
    var deployment =
        (request.function() == ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR
            ? deployments.runtimeDeployment(invocation.deployment().id())
            : deployments.forId(invocation.deployment().id()))
            .orElseThrow(
                () -> new IllegalStateException("El deployment resuelto no está disponible"));
    var credential =
        deployments
            .get(deployment.credentialId())
            .filter(value -> "ACTIVE".equals(value.state()))
            .orElseThrow(
                () -> new IllegalStateException("La credencial del deployment no está activa"));
    Supplier<Duration> remaining = invocation.operation() == null
        ? null : invocation.operation()::remaining;
    Duration timeout = remaining == null ? request.timeout() : remaining.get();
    if (timeout == null || timeout.compareTo(Duration.ofMillis(1)) < 0) {
      throw new InvocationDeadlineExceededException();
    }
    String prompt = request.systemPrompt() + "\n\n" + request.userPrompt();
    var settings = new InferenceSettings(
        "runtime-v2", null, null, null, null, false, DEFAULT_MAX_OUTPUT_TOKENS);
    ProviderInvocation providerInvocation = remaining == null
        ? new ProviderInvocation(deployment.modelId(), prompt, settings, timeout)
        : new ProviderInvocation(deployment.modelId(), prompt, settings, timeout, remaining,
            request.providerRetriesAllowed());
    var reply = gateway.invoke(deployment.id(), credential, providerInvocation);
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
