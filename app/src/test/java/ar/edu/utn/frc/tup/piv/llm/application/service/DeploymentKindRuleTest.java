package ar.edu.utn.frc.tup.piv.llm.application.service;

import static ar.edu.utn.frc.tup.piv.llm.application.service.CodedAssertions.assertCoded;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;

class DeploymentKindRuleTest {

  private static final String JEV_MODEL_ID = "typesafe/jev-1.13";

  @ParameterizedTest
  @EnumSource(ModelFunction.class)
  void jevWithDecisionKindOnlyAllowedInModeratorAndSocialModeration(ModelFunction function) {
    if (function == ModelFunction.MODERATOR || function == ModelFunction.SOCIAL_MODERATION) {
      assertThatCode(() -> DeploymentKindRule.check(function, "decision", JEV_MODEL_ID))
          .doesNotThrowAnyException();
    } else if (function == ModelFunction.EMBEDDING) {
      assertThatThrownBy(() -> DeploymentKindRule.check(function, "decision", JEV_MODEL_ID))
          .satisfies(error -> {
            var coded = assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
                HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", function.name(), "expectedKind", "embedding"));
            org.assertj.core.api.Assertions.assertThat(coded.getMessage())
                .isEqualTo("Embeddings solo admite modelos de embeddings");
          });
    } else {
      assertThatThrownBy(() -> DeploymentKindRule.check(function, "decision", JEV_MODEL_ID))
          .satisfies(error -> {
            var coded = assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
                HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", function.name(), "expectedKind", "chat"));
            org.assertj.core.api.Assertions.assertThat(coded.getMessage())
                .isEqualTo("Jev es un modelo de decisiones: solo sirve para el clasificador del tutor"
                    + " y la moderación del chat");
          });
    }
  }

  @ParameterizedTest
  @EnumSource(ModelFunction.class)
  void legacyJevWithChatKindOnlyAllowedInModeratorAndSocialModeration(ModelFunction function) {
    if (function == ModelFunction.MODERATOR || function == ModelFunction.SOCIAL_MODERATION) {
      assertThatCode(() -> DeploymentKindRule.check(function, "chat", JEV_MODEL_ID))
          .doesNotThrowAnyException();
    } else if (function == ModelFunction.EMBEDDING) {
      assertThatThrownBy(() -> DeploymentKindRule.check(function, "chat", JEV_MODEL_ID))
          .satisfies(error -> {
            var coded = assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
                HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", function.name(), "expectedKind", "embedding"));
            org.assertj.core.api.Assertions.assertThat(coded.getMessage())
                .isEqualTo("Embeddings solo admite modelos de embeddings");
          });
    } else {
      assertThatThrownBy(() -> DeploymentKindRule.check(function, "chat", JEV_MODEL_ID))
          .satisfies(error -> {
            var coded = assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
                HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", function.name(), "expectedKind", "chat"));
            org.assertj.core.api.Assertions.assertThat(coded.getMessage())
                .isEqualTo("Jev es un modelo de decisiones: solo sirve para el clasificador del tutor"
                    + " y la moderación del chat");
          });
    }
  }

  @Test
  void nonJevModelsFollowStandardRules() {
    // Chat en TUTOR y MODERATOR pasa
    assertThatCode(() -> DeploymentKindRule.check(ModelFunction.TUTOR, "chat", "openai/gpt-4o"))
        .doesNotThrowAnyException();
    assertThatCode(() -> DeploymentKindRule.check(ModelFunction.MODERATOR, "chat"))
        .doesNotThrowAnyException();

    // Chat en EMBEDDING falla
    assertThatThrownBy(() -> DeploymentKindRule.check(ModelFunction.EMBEDDING, "chat", "openai/gpt-4o"))
        .satisfies(error -> assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "EMBEDDING", "expectedKind", "embedding")));

    // Embedding en EMBEDDING pasa
    assertThatCode(() -> DeploymentKindRule.check(ModelFunction.EMBEDDING, "embedding", "openai/text-embedding-3"))
        .doesNotThrowAnyException();

    // Embedding fuera de EMBEDDING falla
    assertThatThrownBy(() -> DeploymentKindRule.check(ModelFunction.TUTOR, "embedding", "openai/text-embedding-3"))
        .satisfies(error -> assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "TUTOR", "expectedKind", "chat")));

    // Moderation en SOCIAL_MODERATION pasa
    assertThatCode(() -> DeploymentKindRule.check(ModelFunction.SOCIAL_MODERATION, "moderation", "llama-guard-3-8b"))
        .doesNotThrowAnyException();

    // Moderation fuera de SOCIAL_MODERATION falla
    assertThatThrownBy(() -> DeploymentKindRule.check(ModelFunction.TUTOR, "moderation", "llama-guard-3-8b"))
        .satisfies(error -> assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "TUTOR", "expectedKind", "chat")));
  }

  @Test
  void decisionKindWithoutModelIdTreatsAsDecision() {
    assertThatCode(() -> DeploymentKindRule.check(ModelFunction.MODERATOR, "decision", null))
        .doesNotThrowAnyException();
    assertThatCode(() -> DeploymentKindRule.check(ModelFunction.SOCIAL_MODERATION, "decision", null))
        .doesNotThrowAnyException();

    assertThatThrownBy(() -> DeploymentKindRule.check(ModelFunction.EMBEDDING, "decision", null))
        .satisfies(error -> assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "EMBEDDING", "expectedKind", "embedding")));

    assertThatThrownBy(() -> DeploymentKindRule.check(ModelFunction.TUTOR, "decision", null))
        .satisfies(error -> assertCoded(error, CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
            HttpStatus.UNPROCESSABLE_ENTITY, Map.of("function", "TUTOR", "expectedKind", "chat")));
  }
}
