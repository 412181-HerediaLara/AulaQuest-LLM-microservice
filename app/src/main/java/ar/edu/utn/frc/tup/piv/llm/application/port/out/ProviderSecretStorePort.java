package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Map;
import java.util.UUID;

/** Dónde viven los secretos de una credencial de proveedor (ADR-027 §5).
 * Es el único camino para guardarlos y para leerlos en claro. */
public interface ProviderSecretStorePort {

  /** Guarda (o reemplaza, si ya existían) los secretos de una credencial.
   * @param slot credencial dueña de los secretos y su curso, si tiene
   * @param secrets secretos del adapter (por ejemplo {@code apiKey})
   * @return la referencia con la que se recuperan */
  SecretHandle store(SecretSlot slot, Map<String, String> secrets);

  /** @param handle referencia devuelta por {@link #store}
   * @return los secretos en claro, para armar el material del proveedor */
  Map<String, String> resolve(SecretHandle handle);

  /** Borra los secretos de forma definitiva, todas sus versiones.
   * @param handle referencia devuelta por {@link #store} */
  void destroy(SecretHandle handle);

  /** @return si las altas se escriben en el Vault de la plataforma */
  default boolean writesToVault() {
    return false;
  }

  /** @return si el Vault responde; {@code false} si no está configurado */
  default boolean vaultReachable() {
    return false;
  }

  /**
   * @param credentialId credencial dueña de los secretos
   * @param courseCohortId curso de la credencial, o {@code null}
   * @param ownerUserId docente dueño ("Mis keys", HU 10110), o {@code null}
   * @param organizationId organización dueña: define la ruta de una key nueva
   *     (M10), o {@code null}
   * @param current secreto que la credencial ya tiene en el Vault, o {@code
   *     null}: al rotar se reescribe su misma ruta, sin dejar la key anterior
   *     huérfana
   */
  record SecretSlot(UUID credentialId, UUID courseCohortId, UUID ownerUserId, UUID organizationId,
      SecretHandle current) {
    /** Sin organización ni secreto previo.
     * @param credentialIdParam credencial dueña de los secretos
     * @param courseCohortIdParam curso de la credencial, o {@code null}
     * @param ownerUserIdParam docente dueño, o {@code null} */
    public SecretSlot(UUID credentialIdParam, UUID courseCohortIdParam, UUID ownerUserIdParam) {
      this(credentialIdParam, courseCohortIdParam, ownerUserIdParam, null, null);
    }

    /** Global o de un curso.
     * @param credentialIdParam credencial dueña de los secretos
     * @param courseCohortIdParam curso de la credencial, o {@code null} si es global */
    public SecretSlot(UUID credentialIdParam, UUID courseCohortIdParam) {
      this(credentialIdParam, courseCohortIdParam, null, null, null);
    }
  }

  /** Referencia a secretos guardados; cada almacén define la suya. */
  sealed interface SecretHandle permits LocalSecret, VaultSecret { }

  /** Secretos cifrados en la base con la clave maestra (solo legado y tests).
   * @param encryptedSecrets JSON de secretos cifrado con AES-256-GCM
   * @param nonce nonce usado al cifrar */
  record LocalSecret(byte[] encryptedSecrets, byte[] nonce) implements SecretHandle { }

  /** Secretos en el KV v2 del Vault de la plataforma.
   * @param path ruta relativa al montaje KV
   * @param version versión de KV v2 a leer */
  record VaultSecret(String path, int version) implements SecretHandle { }
}
