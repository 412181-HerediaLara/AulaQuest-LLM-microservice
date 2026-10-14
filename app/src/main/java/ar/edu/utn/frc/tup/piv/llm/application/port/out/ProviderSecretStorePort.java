package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Map;

/** Dónde viven los secretos de una credencial de proveedor (ADR-027 §5).
 * Es el único camino para guardarlos y para leerlos en claro. */
public interface ProviderSecretStorePort {

  /** @param secrets secretos del adapter (por ejemplo {@code apiKey})
   * @return la referencia con la que se recuperan */
  SecretHandle store(Map<String, String> secrets);

  /** @param handle referencia devuelta por {@link #store(Map)}
   * @return los secretos en claro, para armar el material del proveedor */
  Map<String, String> resolve(SecretHandle handle);

  /** Referencia a secretos guardados; cada almacén define la suya. */
  sealed interface SecretHandle permits LocalSecret { }

  /** Secretos cifrados en la base con la clave maestra.
   * @param encryptedSecrets JSON de secretos cifrado con AES-256-GCM
   * @param nonce nonce usado al cifrar */
  record LocalSecret(byte[] encryptedSecrets, byte[] nonce) implements SecretHandle { }
}
