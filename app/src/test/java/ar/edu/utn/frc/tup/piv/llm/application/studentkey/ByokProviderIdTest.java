package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ByokProviderIdTest {
  @ParameterizedTest
  @CsvSource({
      "openai-compatible,https://api.openai.com/v1,openai",
      "openai-compatible,https://API.OPENAI.COM,openai",
      "openai-compatible,https://api.groq.com/openai/v1,api-groq-com",
      "openai-compatible,https://api.deepseek.com,api-deepseek-com",
      "openai-compatible,https://openrouter.ai/api/v1,openrouter-ai",
      "openai-compatible,https://api.mistral.ai/v1,api-mistral-ai",
      "openai-compatible,https://api.together.xyz/v1,api-together-xyz",
      "openai-compatible,https://llm.example.com:8443/v1,llm-example-com-8443",
      "openai-compatible,https://llm.example.com:443/v1,llm-example-com",
      "gemini,,gemini",
      "anthropic,,anthropic"})
  void theIdentifierIsStableAndDerivedFromTheAdapterAndTheHost(String providerKey, String baseUrl, String expected) {
    assertThat(ByokProviderId.of(providerKey, baseUrl)).isEqualTo(expected);
  }

  @Test
  void aLongHostIsCutWithAStableHashAndAlwaysFitsTheColumnAndTheUrl() {
    String url = "https://very-long-subdomain-of-a-provider.regional.example-ai-platform.com/v1";

    String id = ByokProviderId.of("openai-compatible", url);

    assertThat(id).hasSizeLessThanOrEqualTo(32).matches("^[a-z0-9-]{1,32}$");
    assertThat(ByokProviderId.of("openai-compatible", url)).isEqualTo(id);
    assertThat(ByokProviderId.of("openai-compatible", url.replace("regional", "other"))).isNotEqualTo(id);
  }

  @Test
  void anAdapterOrUrlWithoutAnIdentifierGivesNone() {
    assertThat(ByokProviderId.of("onnx-local", null)).isNull();
    assertThat(ByokProviderId.of("openai-compatible", null)).isNull();
    assertThat(ByokProviderId.of("openai-compatible", "not a url")).isNull();
    assertThat(ByokProviderId.host("::::")).isNull();
  }

  @Test
  void theLabelNamesKnownHostsAndFallsBackToTheHost() {
    assertThat(ByokProviderId.label("openai-compatible", "https://api.openai.com/v1")).isEqualTo("OpenAI");
    assertThat(ByokProviderId.label("openai-compatible", "https://api.groq.com/openai/v1")).isEqualTo("Groq");
    assertThat(ByokProviderId.label("openai-compatible", "https://llm.example.com/v1")).isEqualTo("llm.example.com");
    assertThat(ByokProviderId.label("gemini", null)).isEqualTo("Google Gemini");
    assertThat(ByokProviderId.label("anthropic", null)).isEqualTo("Anthropic");
  }

  @Test
  void theDefaultRetentionIsForcedNoStoreOnlyForOfficialOpenAi() {
    assertThat(RetentionClass.defaultFor("openai-compatible", "https://api.openai.com/v1"))
        .isEqualTo(RetentionClass.FORCED_NO_STORE);
    assertThat(RetentionClass.defaultFor("openai-compatible", "https://api.groq.com/v1"))
        .isEqualTo(RetentionClass.UNKNOWN);
    assertThat(RetentionClass.defaultFor("gemini", null)).isEqualTo(RetentionClass.UNKNOWN);
    assertThat(RetentionClass.defaultFor("anthropic", null)).isEqualTo(RetentionClass.UNKNOWN);
  }

  @Test
  void onlyAKnownRetentionServesAssistedLevelsAndTheWorstOfTwoWins() {
    assertThat(RetentionClass.FORCED_NO_STORE.allowsAssistedWithoutAcceptance()).isTrue();
    assertThat(RetentionClass.NOT_VISIBLE_TO_OWNER.allowsAssistedWithoutAcceptance()).isTrue();
    assertThat(RetentionClass.OWNER_VISIBLE_POSSIBLE.allowsAssistedWithoutAcceptance()).isFalse();
    assertThat(RetentionClass.UNKNOWN.allowsAssistedWithoutAcceptance()).isFalse();
    assertThat(RetentionClass.FORCED_NO_STORE.worst(RetentionClass.UNKNOWN)).isEqualTo(RetentionClass.UNKNOWN);
    assertThat(RetentionClass.UNKNOWN.worst(RetentionClass.NOT_VISIBLE_TO_OWNER)).isEqualTo(RetentionClass.UNKNOWN);
    assertThat(RetentionClass.parse(" unknown ")).isEqualTo(RetentionClass.UNKNOWN);
    assertThat(RetentionClass.parse(" ")).isNull();
  }

  @Test
  void theAdapterOfACatalogProviderIsNativeOnlyForGeminiAndAnthropic() {
    assertThat(ByokProviderId.adapterOf("gemini")).isEqualTo("gemini");
    assertThat(ByokProviderId.adapterOf("anthropic")).isEqualTo("anthropic");
    assertThat(ByokProviderId.adapterOf("api-groq-com")).isEqualTo("openai-compatible");
  }
}
