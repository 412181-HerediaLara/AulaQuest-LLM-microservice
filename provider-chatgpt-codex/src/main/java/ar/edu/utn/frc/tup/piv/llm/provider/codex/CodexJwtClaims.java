package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/** Reads the residency mark of a ChatGPT account from the payload of the access
 * token. The signature is not verified: the token already reached the server
 * through the credential store. */
final class CodexJwtClaims {
  /** Claim object that carries the account data of the token. */
  private static final String AUTH_CLAIM = "https://api.openai.com/auth";
  /** Names of the residency claims, in priority order. */
  private static final List<String> RESIDENCY_CLAIMS =
      List.of("chatgpt_data_residency", "chatgpt_compute_residency");
  /** Number of segments of a signed token. */
  private static final int SEGMENTS = 3;
  /** Index of the payload segment. */
  private static final int PAYLOAD_INDEX = 1;
  /** Length unit of a base64 block. */
  private static final int BASE64_BLOCK = 4;
  /** JSON reader for the token payload. */
  private static final ObjectMapper JSON = new ObjectMapper();

  private CodexJwtClaims() { }

  /** @param accessToken credential access token, may be {@code null}
   * @return the residency value, or {@code null} when the token has none */
  static String residency(String accessToken) {
    JsonNode payload = payload(accessToken);
    if (payload == null) {
      return null;
    }
    for (String name : RESIDENCY_CLAIMS) {
      String value = text(payload, name);
      if (value == null) {
        value = text(payload.path(AUTH_CLAIM), name);
      }
      if (value != null) {
        return value;
      }
    }
    return null;
  }

  private static JsonNode payload(String accessToken) {
    if (accessToken == null || accessToken.isBlank()) {
      return null;
    }
    String[] parts = accessToken.split("\\.");
    if (parts.length != SEGMENTS) {
      return null;
    }
    try {
      byte[] decoded = Base64.getUrlDecoder().decode(padded(parts[PAYLOAD_INDEX]));
      return JSON.readTree(new String(decoded, StandardCharsets.UTF_8));
    } catch (IllegalArgumentException | IOException invalid) {
      return null;
    }
  }

  private static String padded(String segment) {
    int remainder = segment.length() % BASE64_BLOCK;
    return remainder == 0 ? segment : segment + "=".repeat(BASE64_BLOCK - remainder);
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.path(field);
    if (!value.isTextual()) {
      return null;
    }
    String text = value.asText().trim();
    return text.isEmpty() ? null : text;
  }
}
