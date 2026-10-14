package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Secretos cifrados en la base con {@code LLM_CREDENTIALS_MASTER_KEY}. */
@Component
public class LocalEncryptedSecretStore implements ProviderSecretStorePort {
  /** Cifra y descifra con la clave maestra. */
  private final EncryptedSecretService crypto;

  /** Serializa el mapa de secretos antes de cifrarlo. */
  private final ObjectMapper json;

  /** @param cryptoParam cifrado AES-256-GCM con la clave maestra
   * @param jsonParam serializador del mapa de secretos */
  public LocalEncryptedSecretStore(EncryptedSecretService cryptoParam, ObjectMapper jsonParam) {
    this.crypto = cryptoParam;
    this.json = jsonParam;
  }

  /** Serializa el mapa a JSON y lo cifra con un nonce nuevo.
   * @param secrets secretos del adapter
   * @return el JSON cifrado y su nonce
   * @throws IllegalArgumentException si el mapa no se puede serializar */
  @Override
  public SecretHandle store(Map<String, String> secrets) {
    try {
      var encrypted = crypto.encrypt(json.writeValueAsString(secrets));
      return new LocalSecret(encrypted.value(), encrypted.nonce());
    } catch (JsonProcessingException exception) {
      throw new IllegalArgumentException("secrets inválidos", exception);
    }
  }

  /** Descifra y deserializa; el mensaje de error nunca incluye el secreto.
   * @param handle secretos cifrados localmente
   * @return los secretos en claro
   * @throws IllegalArgumentException si no es un secreto local
   * @throws IllegalStateException si el contenido no es un JSON válido */
  @Override
  public Map<String, String> resolve(SecretHandle handle) {
    if (!(handle instanceof LocalSecret local)) {
      throw new IllegalArgumentException("El almacén local solo resuelve secretos locales");
    }
    try {
      return json.readValue(
          crypto.decrypt(local.encryptedSecrets(), local.nonce()), new TypeReference<>() { });
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudieron leer los secretos de la credencial", exception);
    }
  }
}
