package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.inference.PracticalInferenceLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Message;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/** Lee el cuerpo exacto del pedido: el hash es de sus bytes UTF-8, así que no
 * pasa por el binding de Spring. Valida el contrato 0.2.0 sin registrar nada
 * del contenido. */
final class InferenceRequestReader {
  /** Única versión de contrato aceptada. */
  private static final int CONTRACT_VERSION = 1;
  /** Único propósito de la versión 1. */
  private static final String PURPOSE = "PRACTICAL_GRADER";
  /** Roles aceptados en esta versión. */
  private static final Set<String> ROLES = Set.of("system", "user");

  /** Lector JSON. */
  private final ObjectMapper mapper;
  /** Cotas de ejecución vigentes. */
  private final PracticalInferenceLimits limits;
  /** Tamaño máximo del cuerpo. */
  private final int maxBytes;

  /** @param mapperParam lector JSON
   * @param limitsParam cotas de ejecución
   * @param maxBytesParam tamaño máximo del cuerpo */
  InferenceRequestReader(ObjectMapper mapperParam, PracticalInferenceLimits limitsParam, int maxBytesParam) {
    this.mapper = mapperParam;
    this.limits = limitsParam;
    this.maxBytes = maxBytesParam;
  }

  /** @param body bytes del cuerpo
   * @param idempotencyKey valor de {@code Idempotency-Key}
   * @return el pedido validado
   * @throws InferenceRequestException 413 o 400 con el campo que no cumple */
  InferenceRequest read(byte[] body, UUID idempotencyKey) {
    if (body == null || body.length == 0) {
      throw InferenceRequestException.invalid("request body is required");
    }
    if (body.length > maxBytes) {
      throw new InferenceRequestException(HttpStatus.PAYLOAD_TOO_LARGE, "payload_too_large",
          "request exceeds " + maxBytes + " bytes");
    }
    JsonNode root = parse(body);
    JsonNode version = root.path("contract_version");
    if (!root.isObject() || !version.isInt() || version.intValue() != CONTRACT_VERSION) {
      throw InferenceRequestException.invalid("contract_version must be 1");
    }
    UUID inferenceId = InferenceJsonFields.uuid(root.path("inference_id"));
    if (!inferenceId.equals(idempotencyKey)) {
      throw InferenceRequestException.invalid("Idempotency-Key must equal inference_id");
    }
    if (!PURPOSE.equals(root.path("purpose").asText(null))) {
      throw InferenceRequestException.invalid("purpose must be PRACTICAL_GRADER");
    }
    return new InferenceRequest(inferenceId, InferenceJsonFields.sha256(body),
        InferenceJsonFields.flag(root.get("evaluator_enabled")), messages(root.path("messages")),
        schema(root.path("response_format")), bounds(root));
  }

  private InferenceRequest.Bounds bounds(JsonNode root) {
    var execution = root.path("execution");
    Long tokens = InferenceJsonFields.positive(execution, "max_output_tokens");
    if (tokens != null && tokens > Integer.MAX_VALUE) {
      throw InferenceRequestException.invalid("max_output_tokens is too large");
    }
    // El contrato promete el menor entre lo pedido y el tope del servicio: se
    // recorta, no se rechaza.
    Integer maxTokens = tokens == null ? null : limits.outputTokens(tokens.intValue());
    Long timeoutMs = InferenceJsonFields.positive(execution, "timeout_ms");
    if (!limits.admitsTimeout(timeoutMs)) {
      throw InferenceRequestException.invalid("timeout_ms exceeds the current policy");
    }
    return new InferenceRequest.Bounds(maxTokens, timeoutMs,
        InferenceJsonFields.reference(root.get("external_reference")));
  }

  private JsonNode parse(byte[] body) {
    try {
      return mapper.readTree(body);
    } catch (IOException e) {
      throw InferenceRequestException.invalid("body is not valid JSON", e);
    }
  }

  private static List<Message> messages(JsonNode node) {
    if (!node.isArray() || node.isEmpty()) {
      throw InferenceRequestException.invalid("messages must have at least one item");
    }
    List<Message> messages = new ArrayList<>();
    boolean hasUser = false;
    for (JsonNode message : node) {
      String role = message.path("role").asText("");
      JsonNode content = message.path("content");
      if (!ROLES.contains(role) || !content.isTextual() || content.textValue().isEmpty()) {
        throw InferenceRequestException.invalid("each message needs role system|user and content");
      }
      hasUser |= "user".equals(role);
      messages.add(new Message(role, content.textValue()));
    }
    if (!hasUser) {
      throw InferenceRequestException.invalid("messages must include at least one user message");
    }
    return messages;
  }

  private static String schema(JsonNode format) {
    if (!"JSON_SCHEMA".equals(format.path("type").asText(null)) || !format.path("schema").isObject()) {
      throw InferenceRequestException.invalid("response_format must be JSON_SCHEMA with an object schema");
    }
    return format.get("schema").toString();
  }
}
