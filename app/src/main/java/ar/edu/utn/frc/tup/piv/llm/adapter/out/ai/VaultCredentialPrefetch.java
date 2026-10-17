package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CredentialPrefetchPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Precarga la key de una credencial en la caché del almacén (HU 10088). */
@Component
public class VaultCredentialPrefetch implements CredentialPrefetchPort {
  /** Registro de la precarga fallida. */
  private static final Logger LOG = LoggerFactory.getLogger(VaultCredentialPrefetch.class);

  /** Credenciales, para conocer la referencia de la key. */
  private final ProviderCredentialPort credentials;

  /** Almacén de keys con su caché. */
  private final ProviderSecretStorePort secrets;

  /** @param credentialsParam credenciales
   * @param secretsParam almacén de keys */
  public VaultCredentialPrefetch(ProviderCredentialPort credentialsParam, ProviderSecretStorePort secretsParam) {
    this.credentials = credentialsParam;
    this.secrets = secretsParam;
  }

  /** {@inheritDoc} */
  @Override
  public void prefetch(UUID credentialId) {
    if (credentialId == null) {
      return;
    }
    try {
      credentials.get(credentialId).ifPresent(credential -> secrets.resolve(credential.secretHandle()));
    } catch (SecretStoreUnavailableException unavailable) {
      LOG.warn("Almacén de claves no disponible al precargar la credencial {}", credentialId);
    } catch (RuntimeException failure) {
      LOG.debug("No se pudo precargar la credencial {} [tipo={}]", credentialId, failure.getClass().getSimpleName());
    }
  }
}
