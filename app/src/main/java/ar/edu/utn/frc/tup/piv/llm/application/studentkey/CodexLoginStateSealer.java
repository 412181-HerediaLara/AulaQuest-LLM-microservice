package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Sella el estado del login de la cuenta de ChatGPT en un handle opaco: el
 * servidor no guarda nada en la base y el cliente no puede leer ni alterar el
 * contenido. La clave se deriva de una propiedad secreta del servicio. */
@Component
public class CodexLoginStateSealer {
  /** Generador de nonces. */
  private static final SecureRandom RANDOM = new SecureRandom();
  /** Longitud del nonce GCM, en bytes. */
  private static final int NONCE_BYTES = 12;
  /** Longitud del tag de autenticación GCM, en bits. */
  private static final int TAG_BITS = 128;
  /** Algoritmo de cifrado. */
  private static final String TRANSFORMATION = "AES/GCM/NoPadding";
  /** Algoritmo con el que se deriva la clave. */
  private static final String DIGEST = "SHA-256";

  /** Serializa y deserializa el estado. */
  private final ObjectMapper json;
  /** Clave derivada, o {@code null} si la propiedad no está configurada. */
  private final SecretKeySpec key;

  /** @param jsonParam serializador JSON
   * @param stateKey secreto del que se deriva la clave de cifrado */
  public CodexLoginStateSealer(ObjectMapper jsonParam,
      @Value("${llm.chatgpt-codex.login-state-key:}") String stateKey) {
    this.json = jsonParam;
    this.key = derive(stateKey);
  }

  /** @return si el servicio puede sellar handles de login */
  public boolean configured() {
    return key != null;
  }

  /** @param state estado del login
   * @return el handle sellado, opaco para el cliente */
  public String seal(LoginState state) {
    requireKey();
    try {
      byte[] nonce = new byte[NONCE_BYTES];
      RANDOM.nextBytes(nonce);
      Cipher cipher = Cipher.getInstance(TRANSFORMATION);
      cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
      byte[] encrypted = cipher.doFinal(json.writeValueAsBytes(Wire.of(state)));
      byte[] payload = new byte[nonce.length + encrypted.length];
      System.arraycopy(nonce, 0, payload, 0, nonce.length);
      System.arraycopy(encrypted, 0, payload, nonce.length, encrypted.length);
      return Base64.getUrlEncoder().withoutPadding().encodeToString(payload);
    } catch (Exception failure) {
      throw new IllegalStateException("No se pudo sellar el estado del login", failure);
    }
  }

  /** @param handle handle sellado
   * @return el estado del login
   * @throws IllegalArgumentException si el handle está alterado o no se puede abrir */
  public LoginState open(String handle) {
    requireKey();
    try {
      byte[] payload = Base64.getUrlDecoder().decode(handle);
      byte[] nonce = new byte[NONCE_BYTES];
      byte[] encrypted = new byte[payload.length - NONCE_BYTES];
      System.arraycopy(payload, 0, nonce, 0, NONCE_BYTES);
      System.arraycopy(payload, NONCE_BYTES, encrypted, 0, encrypted.length);
      Cipher cipher = Cipher.getInstance(TRANSFORMATION);
      cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
      return json.readValue(cipher.doFinal(encrypted), Wire.class).state();
    } catch (Exception failure) {
      throw new IllegalArgumentException("El handle del login no es válido", failure);
    }
  }

  private void requireKey() {
    if (key == null) {
      throw new IllegalStateException("LLM_CHATGPT_CODEX_LOGIN_STATE_KEY es obligatoria");
    }
  }

  private static SecretKeySpec derive(String stateKey) {
    if (stateKey == null || stateKey.isBlank()) {
      return null;
    }
    try {
      byte[] digest = MessageDigest.getInstance(DIGEST).digest(stateKey.getBytes(StandardCharsets.UTF_8));
      return new SecretKeySpec(digest, "AES");
    } catch (Exception failure) {
      throw new IllegalStateException("No se pudo derivar la clave del login", failure);
    }
  }

  // Forma sellada del estado: los campos de LoginState, con el vencimiento en
  // milisegundos para no depender de cómo esté configurado el serializador.
  record Wire(String deviceAuthId, String userCode, UUID studentId, UUID organizationId,
      String consentVersion, long expiresAtMillis) {
    static Wire of(LoginState state) {
      return new Wire(state.deviceAuthId(), state.userCode(), state.studentId(), state.organizationId(),
          state.consentVersion(), state.expiresAt().toEpochMilli());
    }

    LoginState state() {
      return new LoginState(deviceAuthId, userCode, studentId, organizationId, consentVersion,
          Instant.ofEpochMilli(expiresAtMillis));
    }

    @Override
    public String toString() {
      return "Wire[***]";
    }
  }

  // Estado del login que viaja sellado en el handle: intento y código del
  // dispositivo, alumno, organización, consentimiento y vencimiento.
  public record LoginState(String deviceAuthId, String userCode, UUID studentId, UUID organizationId,
      String consentVersion, Instant expiresAt) {
    @Override
    public String toString() {
      return "LoginState[student=" + studentId + ", organization=" + organizationId + ", expiresAt=" + expiresAt
          + ", ***]";
    }
  }
}
