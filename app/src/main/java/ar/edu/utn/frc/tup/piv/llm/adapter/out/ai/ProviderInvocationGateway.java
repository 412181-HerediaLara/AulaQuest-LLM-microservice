package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderDispatchScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.CredentialEconomicAvailability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ChatGptCodexTokenRefresher;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentVerificationPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

/** Core gateway: decrypts only at the boundary and delegates to the selected
 * Strategy. */
@Component
public class ProviderInvocationGateway {
  /** Stage name of the credential preparation. */
  private static final String PREPARATION = "preparation";
  /** Etapa de despacho al proveedor. */
  private static final String PROVIDER_STAGE = "provider";
  /** Etiqueta del proveedor en el temporizador, sin datos de la credencial. */
  private static final String PROVIDER_TAG = "provider";
  /** Código de fallo para operaciones no soportadas por un proveedor. */
  private static final String UNSUPPORTED_OPERATION = "UNSUPPORTED_OPERATION";
  /** Catálogo de adaptadores de proveedor instalados. */
  private final ProviderRegistry registry;
  /** Destinos permitidos para la key de un alumno. */
  private final StudentEndpointPolicy studentEndpoints;

  /** Único camino para leer en claro los secretos de una credencial. */
  private final ProviderSecretStorePort secretStore;

  /** Durable live provider observations. */
  private final DeploymentVerificationPort deploymentObservations;
  /** Suspensiones opt-in, ausente solo en fixtures anteriores. */
  private final CredentialEconomicAvailability availability;
  /** Temporizadores sin etiquetas de usuario, credencial o endpoint. */
  private final MeterRegistry meters;
  /** Organización de la llamada (M3); ausente solo en fixtures anteriores. */
  private final OrganizationScopeContext organizations;
  /** Refresco de la cuenta de ChatGPT; ausente en fixtures anteriores. */
  private ChatGptCodexTokenRefresher tokenRefresher;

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
  public ProviderInvocationGateway(ProviderRegistry registryParam, ProviderSecretStorePort secretStoreParam,
      DeploymentVerificationPort observationsParam) {
    this(registryParam, secretStoreParam, observationsParam, null);
  }

  /** @param registryParam adapters
   * @param secretStoreParam Vault
   * @param observationsParam observaciones
   * @param availabilityParam disponibilidad por revisión */
  public ProviderInvocationGateway(ProviderRegistry registryParam, ProviderSecretStorePort secretStoreParam,
      DeploymentVerificationPort observationsParam, CredentialEconomicAvailability availabilityParam) {
    this(registryParam, secretStoreParam, observationsParam, availabilityParam, null, null);
  }

  /** @param registryParam adapters
   * @param secretStoreParam secretos
   * @param observationsParam observaciones
   * @param availabilityParam disponibilidad
   * @param metersParam métricas
   * @param organizationsParam organización de la llamada */
  public ProviderInvocationGateway(ProviderRegistry registryParam, ProviderSecretStorePort secretStoreParam,
      DeploymentVerificationPort observationsParam, CredentialEconomicAvailability availabilityParam,
      MeterRegistry metersParam, OrganizationScopeContext organizationsParam) {
    this(registryParam, secretStoreParam, observationsParam, availabilityParam, metersParam, organizationsParam,
        new StudentEndpointPolicy(StudentEndpointPolicy.DEFAULT_HOSTS));
  }

  // Constructor de Spring; package-private porque solo lo usan el contenedor
  // y las pruebas de este paquete.
  @Autowired
  ProviderInvocationGateway(ProviderRegistry registryParam, ProviderSecretStorePort secretStoreParam,
      DeploymentVerificationPort observationsParam, CredentialEconomicAvailability availabilityParam,
      MeterRegistry metersParam, OrganizationScopeContext organizationsParam,
      StudentEndpointPolicy endpointsParam) {
    this.registry = registryParam;
    this.secretStore = secretStoreParam;
    this.deploymentObservations = observationsParam;
    this.availability = availabilityParam;
    this.meters = metersParam;
    this.organizations = organizationsParam;
    this.studentEndpoints = endpointsParam;
  }

  /** @param tokenRefresherParam refresco de la cuenta de ChatGPT; sin él las
   *     credenciales se usan tal como están en el Vault */
  @Autowired(required = false)
  void setTokenRefresher(ChatGptCodexTokenRefresher tokenRefresherParam) {
    this.tokenRefresher = tokenRefresherParam;
  }

  /** @param hostsParam hosts de salida de la key del alumno, separados por
   *     coma; vacío no admite ninguno */
  void setStudentHosts(String hostsParam) {
    studentEndpoints.restrictTo(hostsParam);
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

  /** @param providerKey clave del proveedor
   * @param modelId modelo
   * @return lo que ese modelo admite, o {@code null} si el proveedor no está
   *     instalado */
  public ProviderCapabilities capabilitiesFor(String providerKey, String modelId) {
    return registry.isInstalled(providerKey) ? registry.required(providerKey).capabilitiesFor(modelId) : null;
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
    return invoke(deploymentId, credential, invocation, null);
  }

  /** Como el invoke del deployment, pero pide al modelo la salida estructurada.
   * @param deploymentId persisted model deployment identity
   * @param credential resolved provider credentials
   * @param invocation neutral provider request
   * @param format esquema que debe respetar la salida, o {@code null}
   * @return provider response */
  public ProviderReply invoke(UUID deploymentId, ProviderCredentialPort.Credential credential,
      ProviderInvocation invocation, ResponseFormat format) {
    ProviderReply reply = invokeResolved(deploymentId, credential, invocation, format);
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
    return invokeResolved(null, credential, invocation, null);
  }

  private ProviderReply invokeResolved(UUID deploymentId, ProviderCredentialPort.Credential credential,
      ProviderInvocation invocation, ResponseFormat format) {
    preparing();
    studentEndpoints.require(credential);
    var adapter = registry.required(credential.providerKey());
    var material = material(credential);
    var sent = storageRule(credential, invocation);
    try {
      measured(PREPARATION, credential, () -> {
        adapter.validate(material);
        return null;
      });
      return available(credential, () -> PhysicalProviderCall.chat(deploymentId, credential, invocation.modelId(), invocation.prompt(),
          invocation.settings() == null ? null : invocation.settings().maxOutputTokens(),
          () -> measured(PROVIDER_STAGE, credential,
              () -> dispatch(adapter, credential, material, sent, format))));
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
    studentEndpoints.require(credential);
    var adapter = registry.required(credential.providerKey());
    var material = material(credential);
    try {
      measured(PREPARATION, credential, () -> {
        adapter.validate(material);
        return null;
      });
      return available(credential, () -> PhysicalProviderCall.chat(deploymentId, credential, invocation.modelId(), invocation.prompt(),
          invocation.settings() == null ? null : invocation.settings().maxOutputTokens(),
          () -> measured(PROVIDER_STAGE, credential, () -> dispatchStream(adapter, credential,
              material,
              storageRule(credential, new ProviderInvocation(
                  invocation.modelId(), invocation.prompt(), invocation.settings(), invocation.timeout())),
              onDelta))));
    } catch (RuntimeException failure) {
      throw safeFailure(failure, material);
    }
  }

  /** @param deploymentId deployment streamed, metered as a plain invocation
   * @param credential resolved provider credentials
   * @param invocation conversation with native roles
   * @param listener receives text, tool calls and usage as they arrive
   * @param control cancels the call in flight
   * @return completed provider response */
  public ProviderReply stream(UUID deploymentId, ProviderCredentialPort.Credential credential,
      ProviderInvocation invocation, ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener listener,
      ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl control) {
    preparing();
    studentEndpoints.require(credential);
    var adapter = registry.required(credential.providerKey());
    var material = material(credential);
    var sent = storageRule(credential, invocation);
    try {
      measured(PREPARATION, credential, () -> {
        adapter.validate(material);
        return null;
      });
      ProviderReply reply = available(credential, () -> PhysicalProviderCall.chat(deploymentId, credential,
          invocation.modelId(), invocation.prompt(),
          invocation.settings() == null ? null : invocation.settings().maxOutputTokens(),
          () -> measured(PROVIDER_STAGE, credential,
              () -> dispatchStream(adapter, credential, material, sent, listener, control))));
      if (deploymentObservations != null && deploymentId != null) {
        deploymentObservations.recordObservation(deploymentId, reply.providerFingerprint());
      }
      return reply;
    } catch (RuntimeException failure) {
      throw streamFailure(failure, material);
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
    studentEndpoints.require(credential);
    var adapter = registry.required(credential.providerKey());
    var material = material(credential);
    try {
      measured(PREPARATION, credential, () -> {
        adapter.validate(material);
        return null;
      });
      int estimatedInput = request.texts().stream().mapToInt(
          GatewayUsageLog::estimateTokens).sum();
      return available(credential, () -> PhysicalProviderCall.embed(deploymentId, credential,
          request.modelId(), request.texts(), estimatedInput,
          () -> measured(PROVIDER_STAGE, credential, () -> adapter.embed(material, request))));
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
          null, provider.metadata(), withoutSecrets(ProviderException.diagnosticOf(failure), material));
    }
    ProviderFailure metadata = failureMetadata(failure);
    String code = metadata.httpStatus() == null
        ? (metadata.category() == ProviderFailureCategory.TRANSPORT_FAILURE
            ? "PROVIDER_CONNECTION_FAILED" : "PROVIDER_INVOCATION_FAILED")
        : "PROVIDER_HTTP_" + metadata.httpStatus();
    return new ProviderException(code, "El proveedor no pudo completar la operación", null, metadata);
  }

  // Defense in depth over the adapter's excerpt: a diagnostic that still
  // contains any secret of this credential is dropped, never redacted in place.
  private static String withoutSecrets(String diagnostic, ProviderCredentialMaterial material) {
    if (diagnostic == null || material == null) {
      return diagnostic;
    }
    boolean leaks = material.secrets().values().stream()
        .anyMatch(secret -> secret != null && !secret.isBlank() && diagnostic.contains(secret));
    return leaks ? null : diagnostic;
  }

  // A client cancel is not a provider failure: it stays recognizable.
  private static RuntimeException streamFailure(RuntimeException failure,
      ProviderCredentialMaterial material) {
    return failure instanceof ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamCancelledException
        ? failure : safeFailure(failure, material);
  }

  private static RuntimeException safeFailure(RuntimeException failure, ProviderCredentialMaterial material) {
    return failure instanceof EconomicFailure
        ? failure : redacted(failure, material);
  }

  // La key de un alumno pide siempre que el proveedor no guarde el intercambio.
  private static ProviderInvocation storageRule(ProviderCredentialPort.Credential credential,
      ProviderInvocation invocation) {
    return "STUDENT".equals(credential.scopeName()) ? invocation.withoutProviderStorage() : invocation;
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
    requireCallerOrganization(credential);
    return measured("credential", credential, () -> resolveMaterial(credential));
  }

  // M3: toda llamada normal a un proveedor pasa por acá, así que una key de
  // otra organización se rechaza antes de leer su secreto, venga del
  // principal, de un respaldo o del reemplazo de un curso. La personal la
  // paga el docente y sigue a su dueño entre organizaciones (M11). Sin
  // organización en la llamada no hay key que valga.
  private void requireCallerOrganization(ProviderCredentialPort.Credential credential) {
    if (organizations == null || "USER".equals(credential.scopeName())) {
      return;
    }
    UUID owner = credential.organizationId();
    if (owner == null || !organizations.organizationId().map(owner::equals).orElse(false)) {
      throw new ProviderException("FOREIGN_CREDENTIAL", "La key no es de la organización de la llamada", null,
          ProviderFailure.of(ProviderFailureCategory.INVALID_CONFIGURATION));
    }
  }

  private ProviderCredentialMaterial resolveMaterial(ProviderCredentialPort.Credential credential) {
    if (tokenRefresher != null && tokenRefresher.supports(credential)) {
      return refreshedMaterial(credential);
    }
    try {
      var secrets =
          secretStore.resolve(
              credential.secretHandle());
      return new ProviderCredentialMaterial(credential.providerKey(), credential.configuration(), secrets);
    } catch (SecretStoreUnavailableException unavailable) {
      throw storeUnavailable(unavailable);
    } catch (Exception exception) {
      throw new ProviderException(
          "INVALID_CREDENTIAL", "No se pudo preparar la credencial del proveedor", exception);
    }
  }

  // La cuenta de ChatGPT del alumno: sus fallas de refresco ya son del
  // proveedor y se propagan tal cual.
  private ProviderCredentialMaterial refreshedMaterial(ProviderCredentialPort.Credential credential) {
    try {
      return new ProviderCredentialMaterial(credential.providerKey(), credential.configuration(),
          tokenRefresher.refreshIfNeeded(credential));
    } catch (SecretStoreUnavailableException unavailable) {
      throw storeUnavailable(unavailable);
    }
  }

  // HU 10088: no es una falla del proveedor; el registro y la respuesta lo
  // dicen así.
  private static ProviderException storeUnavailable(SecretStoreUnavailableException unavailable) {
    return new ProviderException("SECRET_STORE_UNAVAILABLE", "El almacén de claves no está disponible",
        unavailable, ProviderFailure.of(ProviderFailureCategory.TRANSPORT_FAILURE));
  }


  private ProviderReply dispatch(ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter adapter,
      ProviderCredentialPort.Credential credential, ProviderCredentialMaterial material, ProviderInvocation sent,
      ResponseFormat format) {
    try {
      return format == null ? adapter.invoke(material, sent) : adapter.invoke(material, sent, format);
    } catch (ProviderException failure) {
      ProviderCredentialMaterial refreshed = retryable(failure, credential);
      adapter.validate(refreshed);
      return format == null ? adapter.invoke(refreshed, sent) : adapter.invoke(refreshed, sent, format);
    }
  }

  private ProviderReply dispatchStream(ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter adapter,
      ProviderCredentialPort.Credential credential, ProviderCredentialMaterial material, ProviderInvocation sent,
      Consumer<String> onDelta) {
    try {
      return adapter.stream(material, sent, onDelta);
    } catch (ProviderException failure) {
      ProviderCredentialMaterial refreshed = retryable(failure, credential);
      adapter.validate(refreshed);
      return adapter.stream(refreshed, sent, onDelta);
    }
  }

  private ProviderReply dispatchStream(ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter adapter,
      ProviderCredentialPort.Credential credential, ProviderCredentialMaterial material, ProviderInvocation sent,
      ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener listener,
      ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl control) {
    try {
      return adapter.stream(material, sent, listener, control);
    } catch (ProviderException failure) {
      ProviderCredentialMaterial refreshed = retryable(failure, credential);
      adapter.validate(refreshed);
      return adapter.stream(refreshed, sent, listener, control);
    }
  }

  // Un 401 del adaptador con la cuenta de ChatGPT se reintenta una sola vez con
  // el token refrescado; el resto de las credenciales conserva su
  // comportamiento.
  private ProviderCredentialMaterial retryable(ProviderException failure,
      ProviderCredentialPort.Credential credential) {
    if (tokenRefresher == null || !tokenRefresher.supports(credential)
        || !ChatGptCodexTokenRefresher.unauthorized(failure)) {
      throw failure;
    }
    return new ProviderCredentialMaterial(credential.providerKey(), credential.configuration(),
        tokenRefresher.refreshAfterUnauthorized(credential));
  }

  /** Inferencia explícita; conserva la autorización del controller.
   * @param credential revisión
   * @param invocation prueba real y acotada
   * @param actor administrador autenticado
   * @return respuesta; no se imputa al alumno */
  public ProviderReply administrativeProbe(ProviderCredentialPort.Credential credential,
      ProviderInvocation invocation, CallerIdentity actor) {
    return ProviderCostScope.with(null, () -> availability == null ? invoke(credential, invocation)
        : availability.administrativeProbe(credential, actor, () -> {
          var reply = invoke(credential, invocation);
          if (reply == null || reply.text() == null || reply.text().isBlank()) {
            throw new ProviderException("INVALID_RESPONSE", "La prueba no produjo una inferencia válida", null,
                ProviderFailure.UNKNOWN);
          }
          return reply;
        }));
  }

  private <T> T available(ProviderCredentialPort.Credential credential, Supplier<T> call) {
    return availability == null ? call.get() : availability.execute(credential, call);
  }

  private <T> T measured(String stage, ProviderCredentialPort.Credential credential, Supplier<T> call) {
    if (meters == null) {
      return call.get();
    }
    Timer.Sample sample = Timer.start(meters);
    try {
      return call.get();
    } finally {
      sample.stop(meters.timer("llm.gateway.invocation.stage", "stage", stage, PROVIDER_TAG, credential.providerKey()));
    }
  }
}
