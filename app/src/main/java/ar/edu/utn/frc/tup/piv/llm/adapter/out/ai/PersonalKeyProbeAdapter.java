package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PersonalKeyProbePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionModels;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.DecisionRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Prueba real de una key personal con una inferencia mínima. Reutiliza el
 * camino administrativo del Gateway, que reabre la suspensión y audita, y
 * redacta cualquier falla del proveedor sin filtrar la key. */
@Component
public class PersonalKeyProbeAdapter implements PersonalKeyProbePort {
  /** Mensaje fijo de la prueba. */
  private static final String PROMPT = "Respondé únicamente: conexión operativa.";
  /** Espera máxima de la prueba. */
  private static final Duration TIMEOUT = Duration.ofSeconds(20);
  /** Tope de salida de la prueba. */
  private static final int MAX_OUTPUT_TOKENS = 32;

  /** Keys de los docentes. */
  private final ProviderCredentialPort credentials;
  /** Inferencia real con la key. */
  private final ProviderInvocationGateway gateway;

  /** @param credentialsParam keys de los docentes
   * @param gatewayParam inferencia real con la key */
  public PersonalKeyProbeAdapter(ProviderCredentialPort credentialsParam,
      ProviderInvocationGateway gatewayParam) {
    this.credentials = credentialsParam;
    this.gateway = gatewayParam;
  }

  /** {@inheritDoc} */
  @Override
  public void probe(UUID credentialId, String modelId, CallerIdentity actor) {
    var credential = credentials.get(credentialId)
        .filter(value -> "ACTIVE".equals(value.status().state()))
        .orElseThrow(() -> new CodedException(CatalogCodes.LLM_CREDENTIAL_NOT_ACTIVE,
            "La key no está activa", Map.of("credentialId", credentialId)));
    var material = gateway.material(credential);
    try {
      var invocation = new ProviderInvocation(modelId, PROMPT,
          new InferenceSettings("personal-key-probe", null, null, null, null, false, MAX_OUTPUT_TOKENS), TIMEOUT);
      if (DecisionModels.isDecision(modelId)) {
        invocation = invocation.withDecision(new DecisionRequest(
            "Hola, ¿cómo resuelvo un bucle for?",
            "probe",
            "¿El mensaje es una consulta?",
            Map.of("yes", "Es una consulta", "no", "No es una consulta")));
      }
      gateway.administrativeProbe(credential, invocation, actor);
    } catch (RuntimeException failure) {
      throw ProviderInvocationGateway.redacted(failure, material);
    }
  }
}
