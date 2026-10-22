package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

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

  /** @param values {@code data} array of the catalog response
   * @param groq whether the credential points to Groq, whose catalog is restricted
   * @param capabilitiesFor resolves the inference capabilities of one model id
   * @return chat descriptors sorted by model id */
  static List<ModelDescriptor> chatModels(
      JsonNode values, boolean groq, Function<String, ProviderCapabilities> capabilitiesFor) {
    List<ModelDescriptor> models = new ArrayList<>();
    for (JsonNode value : values) {
      String id = idOf(value);
      if (id.isEmpty() || !OpenAiModelCatalog.isChatModel(id)
          || (groq && !OpenAiModelCatalog.isAllowed(id))) {
        continue;
      }
      models.add(new ModelDescriptor(id, id, null, capabilitiesFor.apply(id), metadataOf(value)));
    }
    models.sort(Comparator.comparing(ModelDescriptor::modelId));
    return List.copyOf(models);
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
}
