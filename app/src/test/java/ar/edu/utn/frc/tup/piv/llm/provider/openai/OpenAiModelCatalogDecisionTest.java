package ar.edu.utn.frc.tup.piv.llm.provider.openai;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OpenAiModelCatalogDecisionTest {
  private static final String OPENROUTER = "https://openrouter.ai/api/v1";
  private static final String GROQ = "https://api.groq.com/openai/v1";
  private static final String OPENAI = "https://api.openai.com/v1";
  private static final String JEV = "typesafe/jev-1.13";

  @Test
  void openRouterOffersJevAsDecisionModel() {
    assertThat(OpenAiModelCatalog.isOfferedDecision(OPENROUTER, JEV)).isTrue();
    assertThat(OpenAiModelCatalog.isOfferedDecision(" https://OpenRouter.ai/api/v1 ", " TYPESAFE/JEV-1.13 ")).isTrue();
    assertThat(OpenAiModelCatalog.decisionModels(OPENROUTER)).containsExactly(JEV);
  }

  @ParameterizedTest
  @ValueSource(strings = {GROQ, OPENAI, "https://llm.frc.utn.edu.ar/v1", "https://proxy.example/openrouter.ai"})
  void otherHostsDoNotOfferJevAsDecision(String baseUrl) {
    assertThat(OpenAiModelCatalog.isOfferedDecision(baseUrl, JEV)).isFalse();
    assertThat(OpenAiModelCatalog.decisionModels(baseUrl)).isEmpty();
  }

  @Test
  void nullAndBlankInputsAreHandledGracefully() {
    assertThat(OpenAiModelCatalog.isOfferedDecision(null, JEV)).isFalse();
    assertThat(OpenAiModelCatalog.isOfferedDecision(OPENROUTER, null)).isFalse();
    assertThat(OpenAiModelCatalog.isOfferedDecision(OPENROUTER, "  ")).isFalse();
    assertThat(OpenAiModelCatalog.decisionModels(null)).isEmpty();
  }

  @Test
  void isRegistrableAcceptsJevOnOpenRouterAndRejectsOnGroqAndOpenAi() {
    assertThat(OpenAiModelCatalog.isRegistrable(OPENROUTER, JEV)).isTrue();
    assertThat(OpenAiModelCatalog.isRegistrable(GROQ, JEV)).isFalse();
    assertThat(OpenAiModelCatalog.isRegistrable(OPENAI, JEV)).isFalse();
  }
}
