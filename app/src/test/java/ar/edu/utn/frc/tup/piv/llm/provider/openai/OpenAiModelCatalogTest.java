package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OpenAiModelCatalogTest {
  private static final ProviderCapabilities BASE =
      new ProviderCapabilities(true, true, true, true, true, true, false, true, false);

  @ParameterizedTest
  @ValueSource(strings = {"gpt-4o", "gpt-4o-mini", "gpt-4.1", "gpt-5-mini", "o3-mini",
      "llama-3.3-70b-versatile", "deepseek-chat", "openai/gpt-4o-mini"})
  void keepsChatModels(String id) {
    assertThat(OpenAiModelCatalog.isChatModel(id)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"text-embedding-3-small", "whisper-1", "tts-1", "gpt-4o-mini-tts",
      "gpt-4o-transcribe", "dall-e-3", "gpt-image-1", "omni-moderation-latest",
      "gpt-4o-realtime-preview", "gpt-4o-audio-preview", "llama-guard-3-8b", "davinci-002",
      "gpt-4o-search-preview", "gpt-5-codex", "  ", ""})
  void discardsModelsThatDoNotChat(String id) {
    assertThat(OpenAiModelCatalog.isChatModel(id)).isFalse();
  }

  @Test
  void discardsNullIds() {
    assertThat(OpenAiModelCatalog.isChatModel(null)).isFalse();
    assertThat(OpenAiModelCatalog.isReasoningModel(null)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"o1", "o3-mini", "o4-mini", "gpt-5", "gpt-5-mini", "gpt-5.1",
      "GPT-5-NANO", "openai/gpt-5-mini"})
  void detectsReasoningModels(String id) {
    assertThat(OpenAiModelCatalog.isReasoningModel(id)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"gpt-4o", "gpt-4.1", "gpt-4o-mini", "llama-3.3-70b-versatile",
      "gpt-50", "ollama3"})
  void doesNotTreatOtherModelsAsReasoning(String id) {
    assertThat(OpenAiModelCatalog.isReasoningModel(id)).isFalse();
  }

  @Test
  void gptFiveChatLatestKeepsSamplingCapabilities() {
    assertThat(OpenAiModelCatalog.isChatModel("gpt-5-chat-latest")).isTrue();
    assertThat(OpenAiModelCatalog.isReasoningModel("gpt-5-chat-latest")).isFalse();
    assertThat(OpenAiModelCatalog.capabilitiesFor("gpt-5-chat-latest", BASE)).isEqualTo(BASE);
  }

  @Test
  void reasoningModelsDropTemperatureTopPAndSeed() {
    var caps = OpenAiModelCatalog.capabilitiesFor("gpt-5-mini", BASE);

    assertThat(caps.temperature()).isFalse();
    assertThat(caps.topP()).isFalse();
    assertThat(caps.seed()).isFalse();
    assertThat(caps.structuredJson()).isTrue();
    assertThat(caps.providerFingerprint()).isTrue();
  }

  private static final String GROQ = "https://api.groq.com/openai/v1";
  private static final String OPENROUTER = "https://openrouter.ai/api/v1";

  @ParameterizedTest
  @ValueSource(strings = {"openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b",
      " OpenAI/GPT-OSS-120B "})
  void groqOffersOnlyTheModelsThePlatformUses(String id) {
    assertThat(OpenAiModelCatalog.isOffered(GROQ, id)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"llama-3.3-70b-versatile", "llama-3.1-8b-instant", "gpt-4o",
      "openai/gpt-oss-safeguard-20b", "gpt-oss-120b", "meta-llama/llama-3.3-70b-instruct",
      "  ", ""})
  void groqHidesEveryOtherModel(String id) {
    assertThat(OpenAiModelCatalog.isOffered(GROQ, id)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b",
      " Qwen/Qwen3.8-27B "})
  void openRouterOffersOnlyTheChosenPaidModels(String id) {
    assertThat(OpenAiModelCatalog.isOffered(OPENROUTER, id)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"openai/gpt-oss-120b:free", "meta-llama/llama-3.3-70b-instruct",
      "meta-llama/llama-3.3-70b-instruct:free",
      "z-ai/glm-4.5", "z-ai/glm-5.3-flash:batch", "openai/gpt-4o", "qwen/qwen3.8-27b:free",
      "  ", ""})
  void openRouterHidesFreeVariantsAndEveryOtherModel(String id) {
    assertThat(OpenAiModelCatalog.isOffered(OPENROUTER, id)).isFalse();
  }

  @Test
  void fixedListsHideNullIds() {
    assertThat(OpenAiModelCatalog.isOffered(GROQ, null)).isFalse();
    assertThat(OpenAiModelCatalog.isOffered(OPENROUTER, null)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://API.GROQ.COM/openai/v1", " https://api.groq.com ",
      "https://OpenRouter.ai/api/v1"})
  void recognizesFixedHostsRegardlessOfCaseAndSpaces(String baseUrl) {
    assertThat(OpenAiModelCatalog.isOffered(baseUrl, "z-ai/glm-4.5")).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://llm.frc.utn.edu.ar/v1", "https://api.openai.com.evil.example/v1",
      "https://api.groq.com.evil.example/v1", "https://proxy.example/api.groq.com",
      "https://openrouter.ai.evil.example/api/v1", "https://proxy.example/openrouter.ai",
      "no es una url", "https://exa mple.com", ""})
  void anyOtherHostOffersEveryModel(String baseUrl) {
    assertThat(OpenAiModelCatalog.isOffered(baseUrl, "z-ai/glm-4.5")).isTrue();
  }

  @Test
  void aMissingBaseUrlOffersEveryModel() {
    assertThat(OpenAiModelCatalog.isOffered(null, "z-ai/glm-4.5")).isTrue();
  }

  @Test
  void regularModelsKeepTheProviderCapabilities() {
    assertThat(OpenAiModelCatalog.capabilitiesFor("gpt-4o", BASE)).isEqualTo(BASE);
  }

  @Test
  void registrationFollowsTheOfferedListPlusTheGroqSafeguard() {
    assertThat(OpenAiModelCatalog.isRegistrable(OPENROUTER, "openai/gpt-oss-120b")).isTrue();
    assertThat(OpenAiModelCatalog.isRegistrable(OPENROUTER, "anthropic/claude-opus-4.6")).isFalse();
    assertThat(OpenAiModelCatalog.isRegistrable(GROQ, "openai/gpt-oss-safeguard-20b")).isTrue();
    assertThat(OpenAiModelCatalog.isRegistrable(OPENROUTER, "openai/gpt-oss-safeguard-20b")).isFalse();
    assertThat(OpenAiModelCatalog.isRegistrable("https://llm.frc.utn.edu.ar/v1", "gpt-5-nano")).isTrue();
  }

  @Test
  void aClassifierIsRegistrableOnlyWhereItIsOffered() {
    assertThat(OpenAiModelCatalog.isRegistrable("https://api.openai.com/v1", "openai/gpt-oss-safeguard-20b"))
        .isFalse();
    assertThat(OpenAiModelCatalog.isRegistrable("http://localhost:11434/v1", "omni-moderation-latest")).isFalse();
    assertThat(OpenAiModelCatalog.isRegistrable("http://localhost:11434/v1", "llama3.2")).isTrue();
  }

  @Test
  void eachHostOffersItsModerationClassifier() {
    assertThat(OpenAiModelCatalog.isOfferedModeration(GROQ, " OpenAI/GPT-OSS-Safeguard-20B ")).isTrue();
    assertThat(OpenAiModelCatalog.isOfferedModeration(GROQ, "omni-moderation-latest")).isFalse();
    assertThat(OpenAiModelCatalog.isOfferedModeration("https://api.openai.com/v1", "omni-moderation-latest"))
        .isTrue();
    assertThat(OpenAiModelCatalog.isOfferedModeration("https://api.openai.com/v1", "text-moderation-latest"))
        .isFalse();
    assertThat(OpenAiModelCatalog.isOfferedModeration(OPENROUTER, "openai/gpt-oss-safeguard-20b")).isFalse();
    assertThat(OpenAiModelCatalog.isOfferedModeration(null, "omni-moderation-latest")).isFalse();
    assertThat(OpenAiModelCatalog.isRegistrable(GROQ, "omni-moderation-latest")).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://api.openai.com/v1", " https://API.OpenAI.com/v1 "})
  void theOfficialOpenAiKeyOffersOnlyOmniModeration(String baseUrl) {
    assertThat(OpenAiModelCatalog.isOffered(baseUrl, "gpt-4.1-mini")).isFalse();
    assertThat(OpenAiModelCatalog.isRegistrable(baseUrl, "gpt-5-nano")).isFalse();
    assertThat(OpenAiModelCatalog.isRegistrable(baseUrl, "omni-moderation-latest")).isTrue();
    assertThat(OpenAiModelCatalog.isModerationOnly(baseUrl)).isTrue();
    assertThat(OpenAiModelCatalog.hasFixedChatList(baseUrl)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"https://api.groq.com/openai/v1", "https://openrouter.ai/api/v1",
      "https://llm.frc.utn.edu.ar/v1", "https://proxy.example/api.openai.com", ""})
  void otherHostsAreNotModerationOnly(String baseUrl) {
    assertThat(OpenAiModelCatalog.isModerationOnly(baseUrl)).isFalse();
  }

  @Test
  void aMissingBaseUrlIsNotModerationOnly() {
    assertThat(OpenAiModelCatalog.isModerationOnly(null)).isFalse();
  }
}
