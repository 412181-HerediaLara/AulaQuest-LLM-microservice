package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelNotRegistrableException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ModelKindsTest {

  @Test
  void jevWithoutRequestedKindIsInferredAsDecision() {
    assertThat(ModelKinds.of("typesafe/jev-1.13", null)).isEqualTo("decision");
    assertThat(ModelKinds.of(" typesafe/jev-1.13 ", "  ")).isEqualTo("decision");
  }

  @Test
  void jevWithRequestedKindDecisionIsAccepted() {
    assertThat(ModelKinds.of("typesafe/jev-1.13", "decision")).isEqualTo("decision");
    assertThat(ModelKinds.of("typesafe/jev-1.13", " DECISION ")).isEqualTo("decision");
  }

  @ParameterizedTest
  @ValueSource(strings = {"chat", "moderation", "embedding"})
  void jevWithNonDecisionKindThrowsModelNotRegistrable(String kind) {
    assertThatThrownBy(() -> ModelKinds.of("typesafe/jev-1.13", kind))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessage("El modelo typesafe/jev-1.13 es un modelo de decisiones.")
        .satisfies(error -> assertThat(((ModelNotRegistrableException) error).field()).isEqualTo("model_id"));
  }

  @Test
  void nonDecisionModelWithDecisionKindThrowsModelNotRegistrable() {
    assertThatThrownBy(() -> ModelKinds.of("openai/gpt-oss-20b", "decision"))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessage("El modelo openai/gpt-oss-20b no es un modelo de decisiones.")
        .satisfies(error -> assertThat(((ModelNotRegistrableException) error).field()).isEqualTo("model_id"));
  }

  @Test
  void unknownKindThrowsUnprocessableWithFourAllowedKinds() {
    assertThatThrownBy(() -> ModelKinds.of("openai/gpt-oss-20b", "unknown-kind"))
        .isInstanceOf(CodedException.class)
        .hasMessage("kind debe ser chat, embedding, moderation o decision")
        .satisfies(error -> {
          var coded = (CodedException) error;
          assertThat(coded.errors()).hasSize(1).first().satisfies(err -> {
            assertThat(err.get("field")).isEqualTo("kind");
            assertThat(err.get("code")).isEqualTo("VALIDATION_INVALID_VALUE");
            assertThat(err.get("params")).isEqualTo(java.util.Map.of("allowed",
                List.of("chat", "embedding", "moderation", "decision")));
          });
        });
  }

  @Test
  void chatModelInferenceAndValidation() {
    assertThat(ModelKinds.of("openai/gpt-oss-20b", null)).isEqualTo("chat");
    assertThat(ModelKinds.of("openai/gpt-oss-20b", "chat")).isEqualTo("chat");
  }

  @Test
  void embeddingModelInferenceAndValidation() {
    assertThat(ModelKinds.of("openai/text-embedding-3-small", null)).isEqualTo("embedding");
    assertThat(ModelKinds.of("openai/text-embedding-3-small", "embedding")).isEqualTo("embedding");
    assertThat(ModelKinds.namedEmbedding("openai/text-embedding-3-small")).isTrue();
    assertThat(ModelKinds.namedEmbedding("openai/gpt-oss-20b")).isFalse();
  }

  @Test
  void moderationClassifierInferenceAndValidation() {
    assertThat(ModelKinds.of("openai/gpt-oss-safeguard-20b", null)).isEqualTo("moderation");
    assertThat(ModelKinds.of("openai/gpt-oss-safeguard-20b", "moderation")).isEqualTo("moderation");
    assertThatThrownBy(() -> ModelKinds.of("openai/gpt-oss-safeguard-20b", "chat"))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessage("El modelo openai/gpt-oss-safeguard-20b es un clasificador de moderación.");
    assertThatThrownBy(() -> ModelKinds.of("openai/gpt-oss-20b", "moderation"))
        .isInstanceOf(ModelNotRegistrableException.class)
        .hasMessage("El modelo openai/gpt-oss-20b no es un clasificador de moderación.");
  }
}
