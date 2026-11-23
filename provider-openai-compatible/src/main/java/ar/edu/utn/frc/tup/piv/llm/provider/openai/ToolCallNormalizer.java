package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.openai.ToolCallMarkupParser.Outcome;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCallMarkupEvents;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Applies {@link ToolCallMarkupParser} to the content of a reply of one request:
 * knows which tools were offered, reports every detection (log line and
 * {@link ToolCallMarkupEvents}) and turns unusable markup into a failure so it
 * is never shown as text. */
final class ToolCallNormalizer {
  /** Stable code of the failure raised for markup that cannot be recovered. */
  static final String UNPARSED_CODE = "TOOL_CALL_MARKUP_UNPARSED";
  /** Provider key reported in logs and metrics. */
  private static final String PROVIDER = "openai-compatible";
  /** Detection log; never carries the markup or its arguments. */
  private static final Logger LOG = LoggerFactory.getLogger(ToolCallNormalizer.class);

  /** Parser of the markup dialects. */
  private final ToolCallMarkupParser parser;
  /** Names of the tools offered in the request. */
  private final Set<String> offered;
  /** Model id of the request. */
  private final String model;

  ToolCallNormalizer(ToolCallMarkupParser parserParam, Set<String> offeredParam, String modelParam) {
    this.parser = parserParam;
    this.offered = offeredParam;
    this.model = modelParam;
  }

  /** @param json mapper for the arguments
   * @param invocation request being answered
   * @return normalizer bound to the tools and model of that request */
  static ToolCallNormalizer forInvocation(ObjectMapper json, ProviderInvocation invocation) {
    Set<String> names = invocation.tools().stream().map(ToolDefinition::name).collect(Collectors.toSet());
    return new ToolCallNormalizer(new ToolCallMarkupParser(json), names, invocation.modelId());
  }

  /** @return whether the request offered any tool, i.e. markup must be handled */
  boolean active() {
    return !offered.isEmpty();
  }

  /** @param content text of the model message
   * @return what the parser found
   * @throws ProviderException {@code TOOL_CALL_MARKUP_UNPARSED} when markup was
   *     detected but could not be recovered; nothing was executed, so the failure
   *     is safe to retry */
  ToolCallMarkupParser.Result normalize(String content) {
    var result = parser.parse(content, offered);
    if (result.outcome() == Outcome.NONE) {
      return result;
    }
    boolean parsed = result.outcome() == Outcome.PARSED;
    LOG.warn("event=tool_call_markup_detected provider={} model={} dialect={} outcome={} calls={}",
        PROVIDER, model, result.dialect(), parsed ? "normalized" : "unparsed", result.calls().size());
    ToolCallMarkupEvents.publish(new ToolCallMarkupEvents.Event(PROVIDER, model, result.dialect(),
        parsed ? ToolCallMarkupEvents.Outcome.NORMALIZED : ToolCallMarkupEvents.Outcome.UNPARSED));
    if (!parsed) {
      throw unparsed();
    }
    return result;
  }

  /** @return the retryable failure for markup that cannot be recovered */
  static ProviderException unparsed() {
    return new ProviderException(UNPARSED_CODE, "El modelo devolvió una llamada a herramienta ilegible", null,
        ProviderFailure.of(ProviderFailureCategory.PROVIDER_FAILURE));
  }
}
