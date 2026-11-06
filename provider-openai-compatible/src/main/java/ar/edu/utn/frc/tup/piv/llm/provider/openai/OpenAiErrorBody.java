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
 * failure plus a sanitized excerpt of {@code error.type} and {@code error.code}.
 * {@code error.message} text is never kept: for REQUEST_TOO_LARGE only the two
 * token counts (limit and requested) are extracted from known size templates and
 * rewritten as numbers, so no provider-echoed prompt or solution text can reach a
 * log or an API answer. */
final class OpenAiErrorBody {
  /** Bodies above this size are not parsed, as in the economic check. */
  private static final int MAX_ERROR_LENGTH = 16_384;
  /** HTTP bad request. */
  private static final int BAD_REQUEST = 400;
  /** OpenAI-style codes that state the prompt does not fit the model. */
  private static final Set<String> CONTEXT_LENGTH_CODES = Set.of("context_length_exceeded");
  /** Shape of a provider type/code token that may be kept verbatim. */
  private static final Pattern SAFE_TOKEN = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");

  /** Limit of a size template ("Limit 8000", "maximum context length is 8192
   * tokens"); only its digits are read. */
  private static final Pattern LIMIT_TOKENS = Pattern.compile(
      "(?i)\\b(?:limit|maximum context length is)\\s+(\\d{1,9})\\b");
  /** Requested size of a size template ("Requested 8188", "resulted in 9001
   * tokens"); only its digits are read. */
  private static final Pattern REQUESTED_TOKENS = Pattern.compile(
      "(?i)\\b(?:requested|resulted in|you requested)\\s+(\\d{1,9})\\b");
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
          failure.category() == ProviderFailureCategory.REQUEST_TOO_LARGE ? sizes(error.path("message")) : null);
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

  /** @param message provider message of a size rejection
   * @return {@code limit_tokens=N; requested_tokens=M} built only from digits the
   *     known size templates carry, or {@code null} when the message has none */
  private static String sizes(JsonNode message) {
    if (message == null || !message.isTextual()) {
      return null;
    }
    String text = message.asText();
    StringBuilder out = new StringBuilder();
    appendCount(out, "limit_tokens", LIMIT_TOKENS, text);
    appendCount(out, "requested_tokens", REQUESTED_TOKENS, text);
    return out.isEmpty() ? null : out.toString();
  }

  private static void appendCount(StringBuilder out, String name, Pattern pattern, String text) {
    var matcher = pattern.matcher(text);
    if (matcher.find()) {
      if (!out.isEmpty()) {
        out.append(", ");
      }
      out.append(name).append('=').append(matcher.group(1));
    }
  }

  private static String excerpt(String type, String code, String sizes) {
    StringBuilder raw = new StringBuilder();
    append(raw, "type", type);
    append(raw, "code", code);
    append(raw, "sizes", sizes);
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
