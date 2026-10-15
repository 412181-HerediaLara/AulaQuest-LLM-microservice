package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.vault.VaultSecretStore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Todas las API keys van al Vault (ADR-027 §1). El cifrado local solo se lee
 * para migrar el legado y solo se escribe con los perfiles test y workbench. */
@Primary
@Component
public class RoutingSecretStore implements ProviderSecretStorePort {
  /** Perfiles en los que se admite guardar sin Vault. */
  private static final Set<String> LOCAL_PROFILES = Set.of("test", "workbench");

  /** Cifrado local con la clave maestra (legado y tests). */
  private final LocalEncryptedSecretStore local;

  /** Vault de la plataforma; ausente si no hay {@code VAULT_ADDR}. */
  private final VaultSecretStore vault;

  /** Si las altas se escriben en el Vault. */
  private final boolean writeToVault;

  /** @param localParam cifrado local
   * @param vaultParam Vault de la plataforma, si está configurado
   * @param store {@code vault} (por defecto) o {@code local}
   * @param environment perfiles activos, para admitir {@code local}
   * @throws IllegalStateException sin Vault, o local fuera de test/workbench */
  public RoutingSecretStore(
      LocalEncryptedSecretStore localParam,
      ObjectProvider<VaultSecretStore> vaultParam,
      @Value("${llm.credentials.store:vault}") String store,
      Environment environment) {
    this.local = localParam;
    this.vault = vaultParam.getIfAvailable();
    this.writeToVault = !"local".equalsIgnoreCase(store.trim());
    if (writeToVault && vault == null) {
      throw new IllegalStateException(
          "Las API keys van al Vault: configurá VAULT_ADDR, VAULT_CACERT y las credenciales del AppRole");
    }
    if (!writeToVault && Arrays.stream(environment.getActiveProfiles()).noneMatch(LOCAL_PROFILES::contains)) {
      throw new IllegalStateException("LLM_CREDENTIALS_STORE=local solo se admite con los perfiles test o workbench");
    }
  }

  /** @return si hay Vault configurado */
  public boolean vaultConfigured() {
    return vault != null;
  }

  /** @return si el Vault responde; falso si no está configurado */
  @Override
  public boolean vaultReachable() {
    return vault != null && vault.reachable();
  }

  /** @return si las altas nuevas van al Vault */
  @Override
  public boolean writesToVault() {
    return writeToVault;
  }

  /** Guarda en el Vault (o local, solo en test y workbench).
   * @param slot credencial y curso
   * @param secrets secretos del adapter
   * @return la referencia escrita */
  @Override
  public SecretHandle store(SecretSlot slot, Map<String, String> secrets) {
    return writeToVault ? vault.store(slot, secrets) : local.store(slot, secrets);
  }

  /** Lee del almacén que indica la referencia.
   * @param handle secreto local o del Vault
   * @return los secretos en claro */
  @Override
  public Map<String, String> resolve(SecretHandle handle) {
    return handle instanceof VaultSecret ? requireVault().resolve(handle) : local.resolve(handle);
  }

  /** Borra en el almacén que indica la referencia.
   * @param handle secreto local o del Vault */
  @Override
  public void destroy(SecretHandle handle) {
    if (handle instanceof VaultSecret) {
      requireVault().destroy(handle);
    } else {
      local.destroy(handle);
    }
  }

  private VaultSecretStore requireVault() {
    if (vault == null) {
      throw new IllegalStateException("La credencial está en el Vault pero no hay VAULT_ADDR configurado");
    }
    return vault;
  }
}
