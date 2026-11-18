package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureNormalizer;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Locale;

/** Turns transport and HTTP failures of the Codex integration into safe provider
 * failures. The provider body is only inspected for its category; its text is
 * never copied into an exception message. */
final class ChatGptCodexFailureMapper {
  /** HTTP bad request. */
  private static final int BAD_REQUEST = 400;
  /** HTTP unauthorized. */
  private static final int UNAUTHORIZED = 401;
  /** HTTP forbidden. */
  private static final int FORBIDDEN = 403;
  /** HTTP capacity limited. */
  private static final int TOO_MANY_REQUESTS = 429;
  /** Markers of a body that reports an exhausted plan or rate limit. */
  private static final List<String> USAGE_LIMIT_MARKERS =
      List.of("usage limit", "usage_limit", "rate limit", "rate_limit", "quota");
  /** Markers of a body that reports a model unavailable to the account. */
  private static final List<String> MODEL_MARKERS =
      List.of("model is not supported", "model_not_supported", "unsupported model");

  private ChatGptCodexFailureMapper() { }

  /** @param status non-2xx HTTP status
   * @param body ephemeral provider body, never retained or copied
   * @return the normalized failure */
  static ProviderException http(int status, String body) {
    String lower = body == null ? "" : body.toLowerCase(Locale.ROOT);
    if (status == UNAUTHORIZED || status == FORBIDDEN) {
      return failure("PROVIDER_AUTHENTICATION_FAILED", "La cuenta de ChatGPT rechazó la credencial",
          ProviderFailureCategory.ACCESS_DENIED, status);
    }
    if (status == TOO_MANY_REQUESTS || containsAny(lower, USAGE_LIMIT_MARKERS)) {
      return failure("PROVIDER_HTTP_429", "La cuenta de ChatGPT alcanzó su límite de uso",
          ProviderFailureCategory.CAPACITY_LIMITED, status);
    }
    if (status == BAD_REQUEST && containsAny(lower, MODEL_MARKERS)) {
      return failure("MODEL_NOT_SUPPORTED", "El modelo no está disponible para la cuenta de ChatGPT",
          ProviderFailureCategory.INVALID_CONFIGURATION, status);
    }
    return new ProviderException("PROVIDER_HTTP_" + status, "El proveedor respondió HTTP " + status,
        null, ProviderFailure.http(status));
  }

  /** @param error error object of a failed streamed response
   * @return the normalized stream failure */
  static ProviderException streamFailure(JsonNode error) {
    String lower = error == null ? "" : error.toString().toLowerCase(Locale.ROOT);
    ProviderFailureCategory category = containsAny(lower, USAGE_LIMIT_MARKERS)
        ? ProviderFailureCategory.CAPACITY_LIMITED : ProviderFailureCategory.PROVIDER_FAILURE;
    return new ProviderException("PROVIDER_STREAM_FAILED", "La cuenta de ChatGPT interrumpió la respuesta",
        null, ProviderFailure.of(category));
  }

  /** @param exception failure raised while invoking the integration
   * @return the original SPI failure, or a normalization of the transport cause */
  static ProviderException normalize(Exception exception) {
    if (exception instanceof ProviderException provider) {
      return provider;
    }
    return ProviderFailureNormalizer.normalize("ChatGPT (Codex) no pudo responder", exception,
        ChatGptCodexFailureMapper::signal);
  }

  private static ProviderFailure signal(Throwable cause) {
    return cause instanceof ProviderException provider ? provider.metadata() : ProviderFailure.UNKNOWN;
  }

  private static ProviderException failure(String code, String message, ProviderFailureCategory category,
      int status) {
    return new ProviderException(code, message, null, new ProviderFailure(category, status));
  }

  private static boolean containsAny(String text, List<String> markers) {
    return markers.stream().anyMatch(text::contains);
  }
}
