package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.RoutingSecretStore;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.SecretSlot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort.VaultSecret;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Todas las API keys van al Vault (ADR-027): al arrancar, pasa al Vault las
 * credenciales que siguen cifradas en la base y borra su cifrado. Corre
 * después de las siembras y es idempotente. */
@Component
public class LegacyCredentialSecretsMigration {
  /** Registro del resultado, sin datos de los secretos. */
  private static final Logger LOG = LoggerFactory.getLogger(LegacyCredentialSecretsMigration.class);

  /** Credenciales a migrar. */
  private final ProviderCredentialRepository repository;

  /** Lee el cifrado local y escribe en el Vault. */
  private final RoutingSecretStore secrets;

  /** @param repositoryParam credenciales
   * @param secretsParam almacén de API keys */
  public LegacyCredentialSecretsMigration(ProviderCredentialRepository repositoryParam, RoutingSecretStore secretsParam) {
    this.repository = repositoryParam;
    this.secrets = secretsParam;
  }

  /** Migra todo lo pendiente; con el Vault caído se detiene y reintenta al
   * próximo arranque.
   * @return cuántas credenciales pasaron al Vault */
  @EventListener(ApplicationReadyEvent.class)
  public int migrate() {
    if (!secrets.writesToVault()) {
      return 0;
    }
    int moved = 0;
    for (UUID id : repository.localSecretCredentialIds()) {
      try {
        if (migrate(id)) {
          moved++;
        }
      } catch (SecretStoreUnavailableException unavailable) {
        LOG.warn("El Vault no responde: quedan credenciales locales sin migrar; se reintenta al arrancar");
        break;
      } catch (IllegalStateException | IllegalArgumentException failure) {
        LOG.warn("No se pudo migrar al Vault la credencial {}: {}", id, failure.getClass().getSimpleName());
      }
    }
    if (moved > 0) {
      LOG.info("Credenciales migradas al Vault: {}", moved);
    }
    return moved;
  }

  private boolean migrate(UUID id) {
    var credential = repository.get(id).orElse(null);
    if (credential == null) {
      return false;
    }
    var values = secrets.resolve(credential.secretHandle());
    var stored = secrets.store(new SecretSlot(id, credential.courseCohortId(), credential.ownerUserId(),
        credential.organizationId(), null), values);
    return stored instanceof VaultSecret vault && repository.moveSecretToVault(id, vault);
  }
}
