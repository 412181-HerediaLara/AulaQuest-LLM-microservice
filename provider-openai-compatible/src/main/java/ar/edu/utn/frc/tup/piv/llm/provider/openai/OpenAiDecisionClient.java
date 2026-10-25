package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.DecisionRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/** Cliente para invocar la API alpha de decisiones tipadas de OpenRouter. */
final class OpenAiDecisionClient {

  /** Sufijo del endpoint de decisiones alpha de OpenRouter. */
  private static final String DECISIONS_ENDPOINT = "/alpha/decisions";
  /** Sufijo de versión 1 en la URL base. */
  private static final String V1_SUFFIX = "/v1";
  /** Clave del encabezado de autorización. */
  private static final String AUTHORIZATION_HEADER = "Authorization";
  /** Clave del encabezado de tipo de contenido. */
  private static final String CONTENT_TYPE_HEADER = "Content-Type";
  /** Prefijo del token Bearer en el encabezado de autorización. */
  private static final String BEARER_PREFIX = "Bearer ";
  /** Tipo de contenido para solicitudes JSON. */
  private static final String APPLICATION_JSON = "application/json";
  /** Tipo de pregunta soportado por el endpoint de decisiones. */
  private static final String CHOICE_TYPE = "choice";
  /** Código de error para respuestas inválidas del proveedor. */
  private static final String INVALID_RESPONSE_CODE = "INVALID_RESPONSE";
  /** Límite inferior del rango de confianza admitido. */
  private static final double MIN_CONFIDENCE = 0.0;
  /** Límite superior del rango de confianza admitido. */
  private static final double MAX_CONFIDENCE = 1.0;

  /** Serializador JSON configurado en la aplicación. */
  private final ObjectMapper json;
  /** Transporte HTTP para despachar solicitudes. */
  private final Function<HttpRequest, String> responseTransport;

  /** @param jsonParam serializador JSON
   * @param transportParam transporte HTTP a ejecutar */
  OpenAiDecisionClient(ObjectMapper jsonParam,
      Function<HttpRequest, String> transportParam) {
    this.json = Objects.requireNonNull(jsonParam, "jsonParam");
    this.responseTransport = Objects.requireNonNull(transportParam,
        "transportParam");
  }

  /** Calcula la URL del endpoint de decisiones.
   * @param baseUrl URL base normalizada del proveedor
   * @return URL absoluta hacia {@code /alpha/decisions} */
  static String decisionUrl(String baseUrl) {
    String clean = baseUrl.replaceFirst("/+$", "");
    String base = clean.endsWith(V1_SUFFIX)
        ? clean.substring(0, clean.length() - V1_SUFFIX.length()) : clean;
    return base + DECISIONS_ENDPOINT;
  }

  /** Construye la solicitud HTTP para la decisión tipada.
   * @param baseUrl URL base normalizada del proveedor
   * @param apiKey clave secreta de autenticación
   * @param invocation parámetros y contenido de la invocación
   * @return solicitud HTTP lista para enviar
   * @throws JsonProcessingException si falla la serialización del cuerpo */
  HttpRequest createRequest(String baseUrl, String apiKey,
      ProviderInvocation invocation) throws JsonProcessingException {
    DecisionRequest decision = invocation.decision();
    ObjectNode payload = json.createObjectNode();
    payload.put("model", invocation.modelId());
    payload.put("state", decision.state());
    ObjectNode questions = payload.putObject("questions");
    ObjectNode question = questions.putObject(decision.questionKey());
    question.put("type", CHOICE_TYPE);
    question.put("instructions", decision.instructions());
    ObjectNode criteria = question.putObject("criteria");
    for (Map.Entry<String, String> entry : decision.criteria().entrySet()) {
      criteria.put(entry.getKey(), entry.getValue());
    }
    String body = json.writeValueAsString(payload);
    return HttpRequest.newBuilder(URI.create(decisionUrl(baseUrl)))
        .timeout(invocation.effectiveTimeout())
        .header(AUTHORIZATION_HEADER, BEARER_PREFIX + apiKey)
        .header(CONTENT_TYPE_HEADER, APPLICATION_JSON)
        .POST(HttpRequest.BodyPublishers.ofString(body))
        .build();
  }

  /** Interpreta la respuesta del proveedor y extrae la decisión.
   * @param responseBody cuerpo de la respuesta en formato JSON
   * @param decision especificación de la decisión solicitada
   * @return respuesta de proveedor con el resultado estructurado */
  ProviderReply parseResponse(String responseBody, DecisionRequest decision) {
    JsonNode root = parseJsonRoot(responseBody);
    JsonNode answer = extractAnswerNode(root, decision.questionKey());
    String choice = extractValidatedChoice(answer, decision);
    JsonNode confidenceNode = extractValidatedConfidence(answer);
    String text = serializeResult(decision.questionKey(), choice,
        confidenceNode);

    JsonNode usage = root.path("usage");
    Integer input = reportedToken(usage, "input_tokens");
    Integer output = reportedToken(usage, "output_tokens");
    int inputTokens = input == null ? 0 : input;
    int outputTokens = output == null ? 0 : output;

    return new ProviderReply(
        text,
        inputTokens,
        outputTokens,
        null,
        new ProviderReply.ReportedUsage(input, output),
        ProviderReply.FinishReason.STOP);
  }

  /** Envía la solicitud de decisión y devuelve la respuesta parseada.
   * @param baseUrl URL base normalizada del proveedor
   * @param apiKey clave secreta de autenticación
   * @param invocation datos de la invocación con la pregunta
   * @return respuesta del proveedor con la opción elegida
   * @throws JsonProcessingException si falla la serialización */
  ProviderReply invoke(String baseUrl, String apiKey,
      ProviderInvocation invocation) throws JsonProcessingException {
    HttpRequest request = createRequest(baseUrl, apiKey, invocation);
    String responseBody = responseTransport.apply(request);
    return parseResponse(responseBody, invocation.decision());
  }

  private JsonNode parseJsonRoot(String responseBody) {
    if (responseBody == null || responseBody.isBlank()) {
      throw invalidResponse("La respuesta del proveedor está vacía", null);
    }
    try {
      JsonNode root = json.readTree(responseBody);
      if (root == null || !root.isObject()) {
        throw invalidResponse("La respuesta del proveedor no es un objeto JSON",
            null);
      }
      return root;
    } catch (JsonProcessingException exception) {
      throw invalidResponse("No se pudo deserializar el JSON de la respuesta",
          exception);
    }
  }

  private JsonNode extractAnswerNode(JsonNode root, String questionKey) {
    JsonNode answers = root.path("answers");
    if (!answers.isObject() || !answers.hasNonNull(questionKey)) {
      throw invalidResponse("La respuesta no contiene answers para la clave "
          + questionKey, null);
    }
    JsonNode answer = answers.path(questionKey);
    if (!answer.isObject()) {
      throw invalidResponse("El campo answer no es un objeto", null);
    }
    return answer;
  }

  private String extractValidatedChoice(JsonNode answer,
      DecisionRequest decision) {
    JsonNode choiceNode = answer.path("choice");
    if (!choiceNode.isTextual() || choiceNode.asText().isBlank()) {
      throw invalidResponse("El campo choice es obligatorio y debe ser texto",
          null);
    }
    String choice = choiceNode.asText().trim();
    if (!decision.criteria().containsKey(choice)) {
      throw invalidResponse(
          "El choice devuelto no coincide con ninguna opción de los criterios",
          null);
    }
    return choice;
  }

  private JsonNode extractValidatedConfidence(JsonNode answer) {
    JsonNode confidenceNode = answer.path("confidence");
    if (!confidenceNode.isNumber()) {
      throw invalidResponse("El campo confidence debe ser numérico", null);
    }
    double confidence = confidenceNode.doubleValue();
    if (Double.isNaN(confidence) || Double.isInfinite(confidence)
        || confidence < MIN_CONFIDENCE || confidence > MAX_CONFIDENCE) {
      throw invalidResponse("El campo confidence debe estar en el rango [0, 1]",
          null);
    }
    return confidenceNode;
  }

  private String serializeResult(String questionKey, String choice,
      JsonNode confidenceNode) {
    ObjectNode replyJson = json.createObjectNode();
    replyJson.put(questionKey, choice);
    replyJson.set("confidence", confidenceNode);
    try {
      return json.writeValueAsString(replyJson);
    } catch (JsonProcessingException exception) {
      throw invalidResponse("No se pudo serializar la decisión devuelta",
          exception);
    }
  }

  private static ProviderException invalidResponse(String message,
      Throwable cause) {
    return new ProviderException(INVALID_RESPONSE_CODE, message, cause,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
  }

  private static Integer reportedToken(JsonNode usage, String field) {
    JsonNode value = usage.path(field);
    return value.isIntegralNumber() && value.canConvertToInt()
        ? value.intValue() : null;
  }
}
