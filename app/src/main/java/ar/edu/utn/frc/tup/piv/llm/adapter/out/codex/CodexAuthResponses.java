package ar.edu.utn.frc.tup.piv.llm.adapter.out.codex;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/** Lectura de las respuestas del servicio de autorización de la cuenta de
 * ChatGPT: campos opcionales, vencimientos y claims del token. */
final class CodexAuthResponses {
  /** Vigencia con la que se asume un pedido si el proveedor no la informa. */
  private static final Duration DEFAULT_EXPIRY = Duration.ofMinutes(15);
  /** Intervalo de consulta por defecto, en segundos. */
  private static final long DEFAULT_INTERVAL_SECONDS = 5L;
  /** Vigencia por defecto del token, en segundos. */
  private static final long DEFAULT_EXPIRES_SECONDS = 3600L;
  /** Corte entre segundos y milisegundos en un vencimiento numérico. */
  private static final long MILLIS_THRESHOLD = 100_000_000_000L;
  /** Partes mínimas de un JWT para leer su payload. */
  private static final int JWT_MIN_PARTS = 2;

  private CodexAuthResponses() { }

  /** @param node objeto JSON, o {@code null}
   * @param field campo a leer
   * @return el texto del campo, o {@code null} si falta */
  static String text(JsonNode node, String field) {
    if (node == null) {
      return null;
    }
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asText();
  }

  /** @param body respuesta del pedido de código
   * @return el intervalo de consulta, en segundos */
  static long intervalOf(JsonNode body) {
    return body != null && body.hasNonNull("interval") ? body.get("interval").asLong(DEFAULT_INTERVAL_SECONDS)
        : DEFAULT_INTERVAL_SECONDS;
  }

  /** @param body respuesta del canje
   * @return la vigencia del token, en segundos */
  static long expiresInOf(JsonNode body) {
    return body != null && body.hasNonNull("expires_in") ? body.get("expires_in").asLong(DEFAULT_EXPIRES_SECONDS)
        : DEFAULT_EXPIRES_SECONDS;
  }

  /** @param body respuesta del pedido de código
   * @param now instante actual
   * @return el vencimiento del pedido */
  static Instant expiresOf(JsonNode body, Instant now) {
    JsonNode node = body == null ? null : body.get("expires_at");
    if (node == null || node.isNull()) {
      return now.plus(DEFAULT_EXPIRY);
    }
    if (node.isNumber()) {
      return instantOf(node.asLong());
    }
    String raw = node.asText();
    if (raw.matches("\\d+")) {
      return instantOf(Long.parseLong(raw));
    }
    try {
      return Instant.parse(raw);
    } catch (RuntimeException invalid) {
      return now.plus(DEFAULT_EXPIRY);
    }
  }

  /** @param json lector del JSON
   * @param accessToken token de acceso (JWT)
   * @return los claims del payload, o un nodo nulo si no se pueden leer */
  static JsonNode claimsOf(ObjectMapper json, String accessToken) {
    try {
      String[] parts = accessToken.split("\\.");
      if (parts.length < JWT_MIN_PARTS) {
        return json.nullNode();
      }
      return json.readTree(Base64.getUrlDecoder().decode(parts[1]));
    } catch (IOException | IllegalArgumentException invalid) {
      return json.nullNode();
    }
  }

  private static Instant instantOf(long value) {
    return value > MILLIS_THRESHOLD ? Instant.ofEpochMilli(value) : Instant.ofEpochSecond(value);
  }
}
