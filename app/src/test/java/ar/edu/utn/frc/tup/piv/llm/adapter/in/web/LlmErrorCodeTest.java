package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class LlmErrorCodeTest {

  @Test
  void codeEqualsTheConstantName() {
    assertThat(LlmErrorCode.LLM_DRAFT_NOT_EDITABLE.code()).isEqualTo("LLM_DRAFT_NOT_EDITABLE");
    assertThat(LlmErrorCode.VALIDATION_ERROR.code()).isEqualTo("VALIDATION_ERROR");
    assertThat(LlmErrorCode.LOOP_SUSPECTED.code()).isEqualTo("LOOP_SUSPECTED");
  }

  @Test
  void statusIsTheCanonicalOne() {
    assertThat(LlmErrorCode.LLM_QUOTA_EXCEEDED.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    assertThat(LlmErrorCode.INTERNAL_ERROR.status()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
  }

  @Test
  void fromFindsKnownCodesAndRejectsUnknownOnes() {
    assertThat(LlmErrorCode.from("UNKNOWN_SKILL_KEY")).isEmpty();
    assertThat(LlmErrorCode.from("LLM_UNKNOWN_SKILL_KEY"))
        .contains(LlmErrorCode.LLM_UNKNOWN_SKILL_KEY);
    assertThat(LlmErrorCode.from(null)).isEmpty();
  }

  @Test
  void moderationBuildsThePrefixedCode() {
    assertThat(LlmErrorCode.moderation("exam_missing"))
        .isEqualTo(LlmErrorCode.LLM_MODERATION_EXAM_MISSING);
    assertThatThrownBy(() -> LlmErrorCode.moderation("not_a_rule"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void everyPreservedBusinessPrefixIsRepresented() {
    assertThat(LlmErrorCode.from("CALIBRATION_ACTIVATION_CONFLICT")).isPresent();
    assertThat(LlmErrorCode.from("SKILL_FORBIDDEN")).isPresent();
    assertThat(LlmErrorCode.from("REQUIRED_RESOURCE_VERSION_CONFLICT")).isPresent();
    assertThat(LlmErrorCode.from("INCIDENT_NOT_FOUND")).isPresent();
  }

  @Test
  void persistenceFailuresKeepTheirLegacyConflictAndValidationStatus() {
    assertThat(LlmErrorCode.LLM_CREDENTIAL_NOT_ACTIVE.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.LLM_CANDIDATE_NOT_FOUND.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.LLM_CANDIDATE_NOT_ACTIVATABLE.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.LLM_REQUEST_IN_PROGRESS.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.LLM_MODEL_NOT_ENABLED.status())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(LlmErrorCode.LLM_SKILL_ORIGIN_NOT_FOUND.status())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(LlmErrorCode.LLM_SKILL_SOURCE_NOT_PUBLIC.status())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(LlmErrorCode.LLM_SKILL_TARGET_ALREADY_EXISTS.status())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
  }
}
