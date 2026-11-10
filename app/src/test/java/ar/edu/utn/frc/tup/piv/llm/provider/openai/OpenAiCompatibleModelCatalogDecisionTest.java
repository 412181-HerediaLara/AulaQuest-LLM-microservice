package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleModelCatalogDecisionTest {
  private static final String OPENROUTER = "https://openrouter.ai/api/v1";
  private static final String GROQ = "https://api.groq.com/openai/v1";
  private static final String OPENAI = "https://api.openai.com/v1";
  private static final String JEV = "typesafe/jev-1.13";

  private static final ProviderCapabilities BASE_CAPS =
      new ProviderCapabilities(true, true, true, false, false, false, false, true, false);

  private final ObjectMapper json = new ObjectMapper();

  @Test
  void openRouterOffersJevWhenNotPublishedInData() {
    var data = json.createArrayNode();
    data.addObject().put("id", "openai/gpt-oss-120b");

    var page = OpenAiCompatibleModelCatalog.offeredModels(data, OPENROUTER, id -> BASE_CAPS);

    assertThat(page.offered())
        .extracting(ModelDescriptor::modelId)
        .containsExactly("openai/gpt-oss-120b", JEV);

    var jevDescriptor = page.offered().stream()
        .filter(m -> JEV.equals(m.modelId()))
        .findFirst()
        .orElseThrow();
    assertThat(jevDescriptor.metadata()).isEmpty();
    assertThat(page.chatCount()).isEqualTo(1);
    assertThat(page.moderationCount()).isEqualTo(1);
  }

  @Test
  void openRouterOffersJevWithMetadataWhenPublishedInDataWithoutDuplication() {
    var data = json.createArrayNode();
    data.addObject().put("id", "openai/gpt-oss-120b");
    data.addObject().put("id", JEV).put("context_length", 8192);

    var page = OpenAiCompatibleModelCatalog.offeredModels(data, OPENROUTER, id -> BASE_CAPS);

    assertThat(page.offered())
        .extracting(ModelDescriptor::modelId)
        .containsExactly("openai/gpt-oss-120b", JEV);

    var jevDescriptor = page.offered().stream()
        .filter(m -> JEV.equals(m.modelId()))
        .findFirst()
        .orElseThrow();
    assertThat(jevDescriptor.metadata()).containsEntry("context_window_tokens", 8192L);
    assertThat(page.chatCount()).isEqualTo(1);
    assertThat(page.moderationCount()).isEqualTo(1);
  }

  @Test
  void groqAndOpenAiDoNotOfferJev() {
    var data = json.createArrayNode();
    data.addObject().put("id", "openai/gpt-oss-120b");
    data.addObject().put("id", JEV);

    var groqPage = OpenAiCompatibleModelCatalog.offeredModels(data, GROQ, id -> BASE_CAPS);
    assertThat(groqPage.offered()).extracting(ModelDescriptor::modelId).doesNotContain(JEV);

    var openAiPage = OpenAiCompatibleModelCatalog.offeredModels(data, OPENAI, id -> BASE_CAPS);
    assertThat(openAiPage.offered()).extracting(ModelDescriptor::modelId).doesNotContain(JEV);
  }
}
