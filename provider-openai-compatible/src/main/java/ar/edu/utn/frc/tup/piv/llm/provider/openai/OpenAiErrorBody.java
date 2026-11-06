package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderErrorExcerpt;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import java.util.regex.Pattern;

/** Reads a non-2xx OpenAI-compatible error body once. Keeps the normalized
 * failure plus a sanitized excerpt of {@code error.type} and {@code error.code};
 * {@code error.message} is kept only for REQUEST_TOO_LARGE (a size template with
 * limit and requested tokens). Other 4xx messages may echo the request. */
final class OpenAiErrorBody {
  /** Bodies above this size are not parsed, as in the economic check. */
  private static final int MAX_ERROR_LENGTH = 16_384;
  /** HTTP bad request. */
  private static final int BAD_REQUEST = 400;
  /** OpenAI-style codes that state the prompt does not fit the model. */
  private static final Set<String> CONTEXT_LENGTH_CODES = Set.of("context_length_exceeded");
  /** Shape of a provider type/code token that may be kept verbatim. */
  private static final Pattern SAFE_TOKEN = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");

  private OpenAiErrorBody() { }

  /** @param status non-2xx HTTP status
   * @param body ephemeral response body, never retained as is
   * @param mapper JSON reader
   * @param message controlled adapter message, never taken from the body
   * @return the provider exception with normalized metadata and a sanitized
   * excerpt */
  static ProviderException exception(int status, String body, ObjectMapper mapper, String message) {
    ProviderFailure failure = OpenAiEconomicFailure.from(status, body, mapper);
    JsonNode error = errorNode(body, mapper);
    String diagnostic = null;
    if (error != null) {
      String code = token(error.path("code"));
      if (status == BAD_REQUEST && code != null && CONTEXT_LENGTH_CODES.contains(code)) {
        failure = new ProviderFailure(ProviderFailureCategory.REQUEST_TOO_LARGE, status, failure.economicExhausted());
      }
      diagnostic = excerpt(token(error.path("type")), code,
          failure.category() == ProviderFailureCategory.REQUEST_TOO_LARGE ? error.path("message").asText(null) : null);
    }
    return new ProviderException("PROVIDER_HTTP_" + status, message, null, failure, diagnostic);
  }

  private static JsonNode errorNode(String body, ObjectMapper mapper) {
    if (body == null || body.isBlank() || body.length() > MAX_ERROR_LENGTH) {
      return null;
    }
    try {
      JsonNode root = mapper.readTree(body);
      JsonNode error = root == null ? null : root.path("error");
      return error != null && error.isObject() ? error : null;
    } catch (JsonProcessingException invalid) {
      return null;
    }
  }

  private static String token(JsonNode node) {
    if (node == null || !node.isValueNode() || node.isNull()) {
      return null;
    }
    String value = node.asText();
    return SAFE_TOKEN.matcher(value).matches() ? value : null;
  }

  private static String excerpt(String type, String code, String message) {
    StringBuilder raw = new StringBuilder();
    append(raw, "type", type);
    append(raw, "code", code);
    append(raw, "message", message);
    return raw.isEmpty() ? null : ProviderErrorExcerpt.sanitize(raw.toString());
  }

  private static void append(StringBuilder raw, String name, String value) {
    if (value == null || value.isBlank()) {
      return;
    }
    if (!raw.isEmpty()) {
      raw.append("; ");
    }
    raw.append(name).append('=').append(value);
  }
}
