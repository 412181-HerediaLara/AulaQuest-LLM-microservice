package ar.edu.utn.frc.tup.piv.llm.adapter.out.vault;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.vault.VaultException;
import org.springframework.vault.core.VaultOperations;
import org.springframework.vault.support.Versioned;
import org.springframework.web.client.RestClientException;

/**
 * API keys de proveedores en el KV v2 del Vault de la plataforma (ADR-027).
 *     Rutas: {@code <prefijo>/orgs/<organización>/global/<id>} y {@code
 *     .../courses/<curso>/<id>} para las keys nuevas (M10), las de antes sin
 *     {@code orgs/<organización>/}, y
 * {@code <prefijo>/users/<docente>/<id>} ("Mis keys").
 */
public class VaultSecretStore implements ProviderSecretStorePort {
  /** Cliente del Vault, ya autenticado con el AppRole del equipo. */
  private final VaultOperations vault;

  /** Montaje del motor KV v2 (por defecto {@code secret}). */
  private final String mount;

  /** Prefijo de las rutas, dentro del espacio del equipo. */
  private final String prefix;

  /** Secretos ya leídos, con vencimiento corto. */
  private final SecretCache cache;

  /** @param vaultParam cliente autenticado
   * @param mountParam montaje KV v2
   * @param prefixParam prefijo de rutas, por ejemplo {@code tpi/g03/llm-providers}
   * @param cacheParam caché de secretos leídos */
  VaultSecretStore(VaultOperations vaultParam, String mountParam, String prefixParam, SecretCache cacheParam) {
    this.vault = vaultParam;
    this.mount = mountParam;
    this.prefix = prefixParam.replaceAll("/+$", "");
    this.cache = cacheParam;
  }

  /** Escribe una versión nueva en la ruta de la credencial.
   * @param slot credencial y curso, que definen la ruta
   * @param secrets secretos del adapter
   * @return ruta y versión escritas
   * @throws SecretStoreUnavailableException si el Vault no responde */
  @Override
  public SecretHandle store(SecretSlot slot, Map<String, String> secrets) {
    String path = pathOf(slot);
    try {
      Versioned.Metadata written = vault.opsForVersionedKeyValue(mount).put(path, Map.copyOf(secrets));
      var handle = new VaultSecret(path, written.getVersion().getVersion());
      cache.evict(path);
      cache.put(handle, secrets);
      return handle;
    } catch (VaultException | RestClientException exception) {
      throw new SecretStoreUnavailableException(exception);
    }
  }

  /** Lee la versión pedida, primero de la caché.
   * @param handle ruta y versión en el Vault
   * @return los secretos en claro
   * @throws IllegalArgumentException si no es un secreto del Vault
   * @throws IllegalStateException si la versión ya no existe
   * @throws SecretStoreUnavailableException si el Vault no responde */
  @Override
  public Map<String, String> resolve(SecretHandle handle) {
    if (!(handle instanceof VaultSecret secret)) {
      throw new IllegalArgumentException("El Vault solo resuelve secretos del Vault");
    }
    return cache.get(secret).orElseGet(() -> read(secret));
  }

  /** Borra la metadata de la ruta, con todas sus versiones.
   * @param handle ruta en el Vault
   * @throws SecretStoreUnavailableException si el Vault no responde */
  @Override
  public void destroy(SecretHandle handle) {
    if (!(handle instanceof VaultSecret secret)) {
      throw new IllegalArgumentException("El Vault solo borra secretos del Vault");
    }
    try {
      vault.delete(mount + "/metadata/" + secret.path());
      cache.evict(secret.path());
    } catch (VaultException | RestClientException exception) {
      throw new SecretStoreUnavailableException(exception);
    }
  }

  /** @return si el Vault responde, está inicializado y no está sellado */
  public boolean reachable() {
    try {
      var health = vault.opsForSys().health();
      return health.isInitialized() && !health.isSealed();
    } catch (VaultException | RestClientException exception) {
      return false;
    }
  }

  private Map<String, String> read(VaultSecret secret) {
    Versioned<Map<String, Object>> found;
    try {
      found = vault.opsForVersionedKeyValue(mount).get(secret.path(), Versioned.Version.from(secret.version()));
    } catch (VaultException | RestClientException exception) {
      throw new SecretStoreUnavailableException(exception);
    }
    if (found == null || !found.hasData()) {
      throw new IllegalStateException("La clave de la credencial no está en el Vault");
    }
    Map<String, String> secrets = new LinkedHashMap<>();
    found.getRequiredData().forEach((key, value) -> secrets.put(key, String.valueOf(value)));
    cache.put(secret, secrets);
    return Map.copyOf(secrets);
  }

  private String pathOf(SecretSlot slot) {
    if (slot.current() instanceof VaultSecret existing) {
      return existing.path();
    }
    if (slot.ownerUserId() != null) {
      return prefix + "/users/" + slot.ownerUserId() + "/" + slot.credentialId();
    }
    String base = slot.organizationId() == null ? prefix : prefix + "/orgs/" + slot.organizationId();
    return slot.courseCohortId() == null
        ? base + "/global/" + slot.credentialId()
        : base + "/courses/" + slot.courseCohortId() + "/" + slot.credentialId();
  }
}
