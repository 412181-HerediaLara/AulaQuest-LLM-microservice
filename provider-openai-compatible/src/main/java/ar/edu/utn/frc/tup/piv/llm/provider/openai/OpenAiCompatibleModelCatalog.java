package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/** Translates the {@code /models} payload of an OpenAI-compatible provider into
 * SPI descriptors, keeping the context window only when the provider publishes
 * it. No default limit is invented. */
final class OpenAiCompatibleModelCatalog {
  /** SPI metadata key with the provider published context window. */
  static final String CONTEXT_WINDOW_TOKENS = "context_window_tokens";
  /** Fields where compatible providers publish the context window. */
  private static final List<String> CONTEXT_WINDOW_FIELDS =
      List.of("context_window", "context_length");

  private OpenAiCompatibleModelCatalog() { }

  /** Resolves the offered models of one catalog page.
   * @param data {@code data} array of the catalog response
   * @param baseUrl base URL of the credential, which may fix the offered list
   * @param capabilitiesFor resolves the inference capabilities of one model id
   * @return offered descriptors plus the chat and non-chat classifier counts */
  static CatalogPage offeredModels(
      JsonNode data, String baseUrl, Function<String, ProviderCapabilities> capabilitiesFor) {
    List<JsonNode> published = children(data).toList();
    List<JsonNode> chat = published.stream()
        .filter(node -> OpenAiModelCatalog.isChatModel(idOf(node))
            && !OpenAiModelCatalog.isOfferedDecision(baseUrl, idOf(node)))
        .toList();
    List<JsonNode> moderation = published.stream()
        .filter(node -> OpenAiModelCatalog.isOfferedModeration(baseUrl, idOf(node)))
        .toList();
    List<String> decisionIds = OpenAiModelCatalog.decisionModels(baseUrl);
    List<ModelDescriptor> decisions = decisionIds.stream()
        .map(id -> published.stream()
            .filter(node -> id.equalsIgnoreCase(idOf(node)))
            .findFirst()
            .map(node -> descriptor(node, capabilitiesFor))
            .orElseGet(() -> new ModelDescriptor(id, id, null, capabilitiesFor.apply(id), Map.of())))
        .toList();

    List<ModelDescriptor> offered = Stream.concat(
            Stream.concat(
                chat.stream().filter(node -> OpenAiModelCatalog.isOffered(baseUrl, idOf(node))),
                moderation.stream())
                .map(node -> descriptor(node, capabilitiesFor)),
            decisions.stream())
        .sorted(Comparator.comparing(ModelDescriptor::modelId))
        .toList();

    int nonChatClassifiers = moderation.size() + decisions.size();
    return new CatalogPage(offered, chat.size(), nonChatClassifiers);
  }

  private static ModelDescriptor descriptor(
      JsonNode model, Function<String, ProviderCapabilities> capabilitiesFor) {
    String id = idOf(model);
    return new ModelDescriptor(id, id, null, capabilitiesFor.apply(id), metadataOf(model));
  }

  private static Stream<JsonNode> children(JsonNode data) {
    if (data == null) {
      return Stream.empty();
    }
    return StreamSupport.stream(data.spliterator(), false);
  }

  private static String idOf(JsonNode model) {
    return model.path("id").asText("").trim();
  }

  private static Map<String, Object> metadataOf(JsonNode model) {
    long contextWindow = contextWindowOf(model);
    return contextWindow > 0 ? Map.of(CONTEXT_WINDOW_TOKENS, contextWindow) : Map.of();
  }

  private static long contextWindowOf(JsonNode model) {
    for (String field : CONTEXT_WINDOW_FIELDS) {
      JsonNode value = model.path(field);
      if (value.isNumber() && value.longValue() > 0) {
        return value.longValue();
      }
    }
    return 0;
  }

  /** Offered models and counts to warn about a stale fixed list.
   * @param offered models the discovery exposes
   * @param chatCount chat models published by the provider
   * @param moderationCount non-chat classifiers (moderation and decision) */
  record CatalogPage(List<ModelDescriptor> offered, int chatCount, int moderationCount) {
  }
}
