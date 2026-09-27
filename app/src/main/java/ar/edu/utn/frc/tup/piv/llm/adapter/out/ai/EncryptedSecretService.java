package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Cifra/descifra secretos de credenciales de proveedor con AES-256-GCM. */
@Component
public class EncryptedSecretService {
  /** Generador aleatorio usado para los nonces de cifrado. */
  private static final SecureRandom RANDOM = new SecureRandom();

  /** Longitud esperada de la clave maestra AES-256, en bytes. */
  private static final int AES_KEY_BYTES = 32;

  /** Longitud del nonce GCM, en bytes. */
  private static final int GCM_NONCE_BYTES = 12;

  /** Longitud del tag de autenticación GCM, en bits. */
  private static final int GCM_TAG_BITS = 128;

  /** Clave maestra AES usada para cifrar/descifrar. */
  private final SecretKeySpec key;

  /** @param encodedKey clave maestra AES-256 en base64 ({@code
   *     LLM_CREDENTIALS_MASTER_KEY})
   * @throws IllegalStateException si falta o no decodifica a 32 bytes */
  public EncryptedSecretService(@Value("${llm.credentials.master-key:}") String encodedKey) {
    if (encodedKey.isBlank()) {
      throw new IllegalStateException("LLM_CREDENTIALS_MASTER_KEY es obligatoria");
    }
    byte[] raw = Base64.getDecoder().decode(encodedKey);
    if (raw.length != AES_KEY_BYTES) {
      throw new IllegalStateException("LLM_CREDENTIALS_MASTER_KEY debe ser base64 de 32 bytes");
    }
    key = new SecretKeySpec(raw, "AES");
  }

  /** Cifra un secreto con AES-256-GCM y un nonce aleatorio nuevo.
   * @param secret texto plano a cifrar.
   * @return el valor cifrado y el nonce usado.
   * @throws IllegalStateException si falla el cifrado. */
  public EncryptedSecret encrypt(String secret) {
    try {
      byte[] nonce = new byte[GCM_NONCE_BYTES];
      RANDOM.nextBytes(nonce);
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, nonce));
      return new EncryptedSecret(cipher.doFinal(secret.getBytes(StandardCharsets.UTF_8)), nonce);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo cifrar la credencial", exception);
    }
  }

  /** Descifra un secreto previamente cifrado con {@link #encrypt(String)}.
   * @param encrypted valor cifrado.
   * @param nonce nonce usado al cifrar.
   * @return el texto plano descifrado.
   * @throws IllegalStateException si falla el descifrado (clave/nonce */
  public String decrypt(byte[] encrypted, byte[] nonce) {
    try {
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, nonce));
      return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo descifrar la credencial", exception);
    }
  }

  /** @param value valor cifrado.
   * @param nonce nonce usado para el cifrado. */
  public record EncryptedSecret(byte[] value, byte[] nonce) { }
}
