package ar.edu.utn.frc.tup.piv.fixtures.adapter.out.jwt;

import ar.edu.utn.frc.tup.piv.fixtures.application.port.out.M2mTokenSignerPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Firma JWT HS256 con javax.crypto, con el mismo secreto de laboratorio que
 * valida el fake-gateway. Solo para laboratorio: nunca usar un secreto real.
 */
public final class Hs256M2mTokenSigner implements M2mTokenSignerPort {

  /** Algoritmo de la MAC. */
  private static final String HMAC_ALGORITHM = "HmacSHA256";
  /** Cabecera fija HS256. */
  private static final String HEADER_JSON = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
  /** Codificador base64url sin relleno. */
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

  /** Secreto HS256 en bytes. */
  private final byte[] secret;
  /** Serializador JSON de claims. */
  private final ObjectMapper mapper;

  /**
   * @param keySecret secreto HS256 de laboratorio, en UTF-8
   * @param objectMapper serializador JSON de claims
   */
  public Hs256M2mTokenSigner(String keySecret, ObjectMapper objectMapper) {
    this.secret = keySecret.getBytes(StandardCharsets.UTF_8);
    this.mapper = objectMapper;
  }

  /** {@inheritDoc} */
  @Override
  public String sign(Map<String, Object> claims) {
    String header = ENCODER.encodeToString(HEADER_JSON.getBytes(StandardCharsets.UTF_8));
    String payload = ENCODER.encodeToString(writeJson(claims));
    String signingInput = header + "." + payload;
    return signingInput + "." + ENCODER.encodeToString(hmac(signingInput));
  }

  private byte[] hmac(String signingInput) {
    try {
      Mac mac = Mac.getInstance(HMAC_ALGORITHM);
      mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
      return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException("HmacSHA256 no disponible en la JVM", ex);
    }
  }

  private byte[] writeJson(Map<String, Object> claims) {
    try {
      return mapper.writeValueAsBytes(claims);
    } catch (JsonProcessingException ex) {
      throw new IllegalStateException("No se pudieron serializar los claims", ex);
    }
  }
}
