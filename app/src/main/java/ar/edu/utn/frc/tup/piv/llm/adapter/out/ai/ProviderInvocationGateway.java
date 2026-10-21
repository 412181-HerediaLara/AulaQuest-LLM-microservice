package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderDispatchScope;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentVerificationPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

/** Core gateway: decrypts only at the boundary and delegates to the selected
 * Strategy. */
@Component
public class ProviderInvocationGateway {
  /** Código de fallo para operaciones no soportadas por un proveedor. */
  private static final String UNSUPPORTED_OPERATION = "UNSUPPORTED_OPERATION";
  /** Catálogo de adaptadores de proveedor instalados. */
  private final ProviderRegistry registry;

  /** Único camino para leer en claro los secretos de una credencial. */
  private final ProviderSecretStorePort secretStore;

  /** Durable live provider observations. */
  private final DeploymentVerificationPort deploymentObservations;

  /** Atajo con el puerto de secretos y sin observaciones de despliegue.
   * @param registryParam catálogo de adaptadores de proveedor instalados.
   * @param secretStoreParam almacén de secretos de las credenciales. */
  public ProviderInvocationGateway(ProviderRegistry registryParam, ProviderSecretStorePort secretStoreParam) {
    this(registryParam, secretStoreParam, null);
  }

  /** Constructor con el puerto de secretos y las observaciones de despliegue.
   * @param registryParam catálogo de adaptadores de proveedor instalados.
   * @param secretStoreParam almacén de secretos de las credenciales.
   * @param observationsParam puerto de observaciones de despliegue. */
  @Autowired
  public ProviderInvocationGateway(ProviderRegistry registryParam, ProviderSecretStorePort secretStoreParam,
      DeploymentVerificationPort observationsParam) {
    this.registry = registryParam;
    this.secretStore = secretStoreParam;
    this.deploymentObservations = observationsParam;
  }

  /** Atajo con el almacén local (secretos cifrados con la clave maestra).
   * @param registryParam catálogo de adaptadores de proveedor instalados.
   * @param secretsParam servicio de descifrado de secretos.
   * @param jsonParam deserializador de secretos. */
  public ProviderInvocationGateway(
      ProviderRegistry registryParam, EncryptedSecretService secretsParam, ObjectMapper jsonParam) {
    this(registryParam, new LocalEncryptedSecretStore(secretsParam, jsonParam), null);
  }

  /** Almacén local con observaciones de despliegue.
   * @param registryParam catálogo de adaptadores de proveedor instalados.
   * @param secretsParam servicio de descifrado de secretos.
   * @param jsonParam deserializador de secretos.
   * @param observationsParam puerto de observaciones de despliegue. */
  public ProviderInvocationGateway(ProviderRegistry registryParam, EncryptedSecretService secretsParam,
      ObjectMapper jsonParam, DeploymentVerificationPort observationsParam) {
    this(registryParam, new LocalEncryptedSecretStore(secretsParam, jsonParam), observationsParam);
  }

  /** @param credential credencial a usar (secretos descifrados recién acá)
   * @param modelId modelo a invocar.
   * @param prompt prompt a enviar.
   * @param settings parámetros de inferencia.
   * @param timeout timeout de la llamada.
   * @return la respuesta del proveedor. */
  public ProviderReply invoke(
      ProviderCredentialPort.Credential credential,
      String modelId,
      String prompt,
      InferenceSettings settings,
      Duration timeout) {
    return invoke(credential, new ProviderInvocation(modelId, prompt, settings, timeout));
  }

  /** Invokes a provider and persists its reported fingerprint for this deployment.
   * @param deploymentId persisted model deployment identity
   * @param credential resolved provider credentials
   * @param invocation neutral provider request
   * @return provider response */
  public ProviderReply invoke(UUID deploymentId,
      ProviderCredentialPort.Credential credential, ProviderInvocation invocation) {
    ProviderReply reply = invokeResolved(deploymentId, credential, invocation);
    if (deploymentObservations != null && deploymentId != null) {
      deploymentObservations.recordObservation(deploymentId, reply.providerFingerprint());
    }
    return reply;
  }

  /** @param credential credencial resuelta
   * @param invocation opciones neutrales de la llamada al provider
   * @return respuesta del proveedor */
  public ProviderReply invoke(
      ProviderCredentialPort.Credential credential,
      ProviderInvocation invocation) {
    return invokeResolved(null, credential, invocation);
  }

  private ProviderReply invokeResolved(UUID deploymentId, ProviderCredentialPort.Credential credential,
      ProviderInvocation invocation) {
    preparing();
    var adapter = registry.required(credential.providerKey());
    var material = material(credential);
    try {
      adapter.validate(material);
      return PhysicalProviderCall.chat(deploymentId, credential, invocation.modelId(), invocation.prompt(),
          invocation.settings() == null ? null : invocation.settings().maxOutputTokens(), () -> adapter.invoke(material, invocation));
    } catch (RuntimeException failure) {
      throw safeFailure(failure, material);
    }
  }

  /** @param credential credencial a usar (secretos descifrados recién acá)
   * @param invocation modelo, prompt, parámetros y timeout de la llamada.
   * @param onDelta callback invocado con cada fragmento de la respuesta.
   * @return la respuesta completa del proveedor, una vez terminado */
  public ProviderReply stream(
      ProviderCredentialPort.Credential credential,
      StreamInvocation invocation,
      Consumer<String> onDelta) {
    return streamResolved(null, credential, invocation, onDelta);
  }

  private ProviderReply streamResolved(UUID deploymentId, ProviderCredentialPort.Credential credential,
      StreamInvocation invocation, Consumer<String> onDelta) {
    preparing();
    var adapter = registry.required(credential.providerKey());
    var material = material(credential);
    try {
      adapter.validate(material);
      return PhysicalProviderCall.chat(deploymentId, credential, invocation.modelId(), invocation.prompt(),
          invocation.settings() == null ? null : invocation.settings().maxOutputTokens(), () -> adapter.stream(
          material,
          new ProviderInvocation(
              invocation.modelId(), invocation.prompt(), invocation.settings(), invocation.timeout()),
          onDelta));
    } catch (RuntimeException failure) {
      throw safeFailure(failure, material);
    }
  }

  /** Persists the completed stream's provider fingerprint.
   * @param deploymentId persisted deployment identity
   * @param credential resolved provider credentials
   * @param invocation neutral provider request
   * @param onDelta callback for response fragments
   * @return completed provider response */
  public ProviderReply stream(UUID deploymentId,
      ProviderCredentialPort.Credential credential, StreamInvocation invocation,
      Consumer<String> onDelta) {
    ProviderReply reply = streamResolved(deploymentId, credential, invocation, onDelta);
    if (deploymentObservations != null && deploymentId != null) {
      deploymentObservations.recordObservation(deploymentId, reply.providerFingerprint());
    }
    return reply;
  }

  /** @param credential credencial a usar (secretos descifrados recién acá)
   * @param request modelo, textos y rol de los textos.
   * @return un vector por texto, en el mismo orden. */
  public ProviderEmbeddings embed(
      ProviderCredentialPort.Credential credential, ProviderEmbeddingRequest request) {
    return embed(null, credential, request);
  }

  /** Conserva la identidad del deployment ya seleccionado.
   * @param deploymentId deployment real
   * @param credential credencial resuelta
   * @param request lote a vectorizar
   * @return vectores del proveedor */
  public ProviderEmbeddings embed(UUID deploymentId,
      ProviderCredentialPort.Credential credential, ProviderEmbeddingRequest request) {
    preparing();
    var adapter = registry.required(credential.providerKey());
    var material = material(credential);
    try {
      adapter.validate(material);
      int estimatedInput = request.texts().stream().mapToInt(
          GatewayUsageLog::estimateTokens).sum();
      return PhysicalProviderCall.embed(deploymentId, credential, request.modelId(), request.texts(), estimatedInput,
          () -> adapter.embed(material, request));
    } catch (ProviderException failure) {
      if (UNSUPPORTED_OPERATION.equals(failure.code())) {
        throw failure;
      }
      throw safeFailure(failure, material);
    } catch (RuntimeException failure) {
      throw safeFailure(failure, material);
    }
  }

  /** El proveedor puede incluir secretos, headers o su body en el error: no se
   * publica ningún detalle del proveedor.
   * @param failure error del proveedor
   * @param material credencial descifrada de la invocación
   * @return el error equivalente, sin valores secretos */
  public static ProviderException redacted(
      RuntimeException failure, ProviderCredentialMaterial material) {
    ProviderException provider = providerCause(failure);
    if (provider != null) {
      return new ProviderException(provider.code(), "El proveedor no pudo completar la operación",
          null, provider.metadata());
    }
    ProviderFailure metadata = failureMetadata(failure);
    String code = metadata.httpStatus() == null
        ? (metadata.category() == ProviderFailureCategory.TRANSPORT_FAILURE
            ? "PROVIDER_CONNECTION_FAILED" : "PROVIDER_INVOCATION_FAILED")
        : "PROVIDER_HTTP_" + metadata.httpStatus();
    return new ProviderException(code, "El proveedor no pudo completar la operación", null, metadata);
  }

  private static RuntimeException safeFailure(RuntimeException failure, ProviderCredentialMaterial material) {
    return failure instanceof EconomicFailure
        ? failure : redacted(failure, material);
  }

  private static void preparing() {
    ProviderDispatchScope.mark(
        ProviderDispatchScope.Stage.PREPARING);
  }

  private static ProviderException providerCause(Throwable failure) {
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
      if (cause instanceof ProviderException provider) {
        return provider;
      }
    }
    return null;
  }

  private static ProviderFailure failureMetadata(Throwable failure) {
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
      if (cause instanceof RestClientResponseException response) {
        return ProviderFailure.http(response.getStatusCode().value());
      }
      if (cause instanceof ConnectException || cause instanceof SocketException
          || cause instanceof UnknownHostException) {
        return ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE);
      }
    }
    return ProviderFailure.UNKNOWN;
  }

  /** @param modelId modelo a invocar.
   * @param prompt prompt a enviar.
   * @param settings parámetros de inferencia.
   * @param timeout timeout de la llamada. */
  public record StreamInvocation(
      String modelId, String prompt, InferenceSettings settings, Duration timeout) { }

  /** Descifra y prepara los secretos de una credencial para pasarlos al
   * adaptador del proveedor.
   * @param credential credencial cuyos secretos se descifran.
   * @return el material listo para invocar al proveedor.
   * @throws ProviderException si no se puede descifrar o deserializar */
  public ProviderCredentialMaterial material(ProviderCredentialPort.Credential credential) {
    try {
      var secrets =
          secretStore.resolve(
              credential.secretHandle());
      return new ProviderCredentialMaterial(credential.providerKey(), credential.configuration(), secrets);
    } catch (SecretStoreUnavailableException unavailable) {
      // HU 10088: no es una falla del proveedor; el registro y la respuesta lo
      // dicen así.
      throw new ProviderException("SECRET_STORE_UNAVAILABLE", "El almacén de claves no está disponible",
          unavailable, ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE));
    } catch (Exception exception) {
      throw new ProviderException(
          "INVALID_CREDENTIAL", "No se pudo preparar la credencial del proveedor", exception);
    }
  }
}
