package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference;

import com.fasterxml.jackson.databind.JsonNode;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

/** Campos sueltos del pedido de inferencia: cada uno es opcional salvo el id
 * y, si viene, tiene que tener el tipo del contrato. */
final class InferenceJsonFields {
  /** Largo máximo de la referencia del llamador. */
  private static final int MAX_REFERENCE = 255;

  private InferenceJsonFields() {
    // Utilitaria.
  }

  /** @param node valor de {@code inference_id}
   * @return el id
   * @throws InferenceRequestException si no es un UUID */
  static UUID uuid(JsonNode node) {
    try {
      return UUID.fromString(node.asText(""));
    } catch (IllegalArgumentException e) {
      throw InferenceRequestException.invalid("inference_id must be a UUID", e);
    }
  }

  /** @param node valor de {@code evaluator_enabled}, o {@code null}
   * @return la flag, o {@code null} si no vino */
  static Boolean flag(JsonNode node) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isBoolean()) {
      throw InferenceRequestException.invalid("evaluator_enabled must be a boolean");
    }
    return node.booleanValue();
  }

  /** @param node valor de {@code external_reference}, o {@code null}
   * @return la referencia, o {@code null} si no vino */
  static String reference(JsonNode node) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isTextual() || node.textValue().length() > MAX_REFERENCE) {
      throw InferenceRequestException.invalid("external_reference must be a string of up to 255 characters");
    }
    return node.textValue();
  }

  /** @param parent objeto que lo contiene
   * @param field nombre del campo
   * @return el entero positivo, o {@code null} si no vino */
  static Long positive(JsonNode parent, String field) {
    JsonNode node = parent.get(field);
    if (node == null || node.isNull()) {
      return null;
    }
    if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 1) {
      throw InferenceRequestException.invalid(field + " must be a positive integer");
    }
    return node.longValue();
  }

  /** @param body bytes exactos del cuerpo
   * @return SHA-256 en hexadecimal */
  static String sha256(byte[] body) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }
}
