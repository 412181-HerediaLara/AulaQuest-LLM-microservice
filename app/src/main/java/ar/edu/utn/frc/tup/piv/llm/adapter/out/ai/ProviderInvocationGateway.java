package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddingRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderEmbeddings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Core gateway: decrypts only at the boundary and delegates to the selected
 * Strategy. */
@Component
public class ProviderInvocationGateway {
  /** Catálogo de adaptadores de proveedor instalados. */
  private final ProviderRegistry registry;

  /** Único camino para leer en claro los secretos de una credencial. */
  private final ProviderSecretStorePort secretStore;

  /** @param registryParam catálogo de adaptadores de proveedor instalados.
   * @param secretStoreParam almacén de secretos de las credenciales. */
  @Autowired
  public ProviderInvocationGateway(ProviderRegistry registryParam, ProviderSecretStorePort secretStoreParam) {
    this.registry = registryParam;
    this.secretStore = secretStoreParam;
  }

  /** Atajo con el almacén local (secretos cifrados con la clave maestra).
   * @param registryParam catálogo de adaptadores de proveedor instalados.
   * @param secretsParam servicio de descifrado de secretos.
   * @param jsonParam deserializador de secretos. */
  public ProviderInvocationGateway(
      ProviderRegistry registryParam, EncryptedSecretService secretsParam, ObjectMapper jsonParam) {
    this(registryParam, new LocalEncryptedSecretStore(secretsParam, jsonParam));
  }

  /** @param credential credencial a usar (secretos descifrados recién acá)
   * @param modelId modelo a invocar.
   * @param prompt prompt a enviar.
   * @param settings parámetros de inferencia.
   * @param timeout timeout de la llamada.
   * @return la respuesta del proveedor. */
  public ProviderReply invoke(
      ProviderCredentialRepository.Credential credential,
      String modelId,
      String prompt,
      InferenceSettings settings,
      Duration timeout) {
    return invoke(credential, new ProviderInvocation(modelId, prompt, settings, timeout));
  }

  /** @param credential credencial resuelta
   * @param invocation opciones neutrales de la llamada al provider
   * @return respuesta del proveedor */
  public ProviderReply invoke(
      ProviderCredentialRepository.Credential credential,
      ProviderInvocation invocation) {
    var adapter = registry.required(credential.providerKey());
    var material = material(credential);
    adapter.validate(material);
    return adapter.invoke(material, invocation);
  }

  /** @param credential credencial a usar (secretos descifrados recién acá)
   * @param invocation modelo, prompt, parámetros y timeout de la llamada.
   * @param onDelta callback invocado con cada fragmento de la respuesta.
   * @return la respuesta completa del proveedor, una vez terminado */
  public ProviderReply stream(
      ProviderCredentialRepository.Credential credential,
      StreamInvocation invocation,
      Consumer<String> onDelta) {
    var adapter = registry.required(credential.providerKey());
    var material = material(credential);
    adapter.validate(material);
    return adapter.stream(
        material,
        new ProviderInvocation(
            invocation.modelId(), invocation.prompt(), invocation.settings(), invocation.timeout()),
        onDelta);
  }

  /** @param credential credencial a usar (secretos descifrados recién acá)
   * @param request modelo, textos y rol de los textos.
   * @return un vector por texto, en el mismo orden. */
  public ProviderEmbeddings embed(
      ProviderCredentialRepository.Credential credential, ProviderEmbeddingRequest request) {
    var adapter = registry.required(credential.providerKey());
    var material = material(credential);
    try {
      adapter.validate(material);
      return adapter.embed(material, request);
    } catch (RuntimeException failure) {
      throw redacted(failure, material);
    }
  }

  /** El proveedor puede meter la credencial en su error (#3946): sale con los
   * secretos en {@code ****}, sin la causa (solo su tipo) y con igual código.
   * @param failure error del proveedor
   * @param material credencial descifrada de la invocación
   * @return el error equivalente, sin valores secretos */
  static ProviderException redacted(RuntimeException failure, ProviderCredentialMaterial material) {
    StringBuilder message = new StringBuilder(redact(failure.getMessage(), material));
    if (failure.getCause() != null) {
      message.append(" (causa: ").append(failure.getCause().getClass().getSimpleName()).append(')');
    }
    // La categoría y la metadata segura se conservan: el Gateway decide
    // reintentos y breaker con ellas.
    return failure instanceof ProviderException provider
        ? new ProviderException(provider.code(), message.toString(), null, provider.metadata())
        : new ProviderException("PROVIDER_INVOCATION_FAILED", message.toString());
  }

  private static String redact(String text, ProviderCredentialMaterial material) {
    if (text == null) {
      return "El proveedor no pudo responder";
    }
    String safe = text;
    for (String secret : material.secrets().values()) {
      if (secret != null && !secret.isBlank()) {
        safe = safe.replace(secret, "****");
      }
    }
    return safe;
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
  public ProviderCredentialMaterial material(ProviderCredentialRepository.Credential credential) {
    try {
      var secrets =
          secretStore.resolve(
              new ProviderSecretStorePort.LocalSecret(credential.encryptedSecrets(), credential.nonce()));
      return new ProviderCredentialMaterial(credential.providerKey(), credential.configuration(), secrets);
    } catch (Exception exception) {
      throw new ProviderException(
          "INVALID_CREDENTIAL", "No se pudo preparar la credencial del proveedor", exception);
    }
  }
}
