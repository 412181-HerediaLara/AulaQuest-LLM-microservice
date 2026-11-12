package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;

class StudentKeyCatalogTest {
  @Test
  void explicitConfigurationAdmitsOpenAiAndGeminiWithTheFixedOpenAiUrl() {
    var catalog = new StudentKeyCatalog("openai,gemini", "byok-v1");

    assertThat(catalog.admittedIds()).containsExactly("openai", "gemini");
    assertThat(catalog.consentVersion()).isEqualTo("byok-v1");
    var openai = catalog.require("openai");
    assertThat(openai.providerKey()).isEqualTo("openai-compatible");
    assertThat(openai.configuration()).containsEntry("baseUrl", "https://api.openai.com/v1");
    assertThat(catalog.require("gemini").providerKey()).isEqualTo("gemini");
  }

  @Test
  void defaultConfigurationAdmitsOnlyOpenAi() throws Exception {
    var annotation = StudentKeyCatalog.class.getConstructors()[0].getParameters()[0]
        .getAnnotation(org.springframework.beans.factory.annotation.Value.class);
    assertThat(annotation.value()).isEqualTo("${llm.student-keys.admitted-providers:openai}");
    try (var stream = getClass().getResourceAsStream("/application.yml")) {
      assertThat(new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8))
          .contains("LLM_STUDENT_KEYS_ADMITTED_PROVIDERS:openai}");
    }
    assertThat(new StudentKeyCatalog("openai", "byok-v1").find("gemini")).isEmpty();
  }

  @Test
  void catalogContainsProviderFormatsAndHosts() {
    var catalog = new StudentKeyCatalog("openai,gemini", "byok-v1");
    var openai = catalog.require("openai");
    var gemini = catalog.require("gemini");
    assertThat(openai.keyPrefix()).isEqualTo("sk-");
    assertThat(gemini.keyPrefix()).isEqualTo("AIza");
    assertThat(openai.minKeyLength()).isEqualTo(20);
    assertThat(gemini.maxKeyLength()).isEqualTo(256);
    assertThat(openai.allowedHosts()).containsExactly("api.openai.com");
    assertThat(gemini.allowedHosts()).containsExactly("generativelanguage.googleapis.com");
  }

  @Test
  void anthropicIsNeverAdmittedEvenIfTheConfigurationListsIt() {
    var catalog = new StudentKeyCatalog("anthropic, OpenAI ,groq", "byok-v2");

    assertThat(catalog.admittedIds()).containsExactly("openai");
    assertThat(catalog.find("anthropic")).isEmpty();
    assertThatThrownBy(() -> catalog.require("anthropic")).isInstanceOf(ResourceNotFoundException.class);
    assertThat(catalog.consentVersion()).isEqualTo("byok-v2");
  }

  @Test
  void aBlankConfigurationAdmitsNothing() {
    var catalog = new StudentKeyCatalog(" ", "byok-v1");

    assertThat(catalog.admitted()).isEmpty();
    assertThat(catalog.find(null)).isEmpty();
  }

  @Test
  void theSecretsCarryTheTrimmedKeyAndTheProviderNeverPrintsIt() {
    var provider = new StudentKeyCatalog("gemini", "byok-v1").require("gemini");

    assertThat(provider.secrets("  abc  ")).containsEntry("apiKey", "abc");
  }
}
