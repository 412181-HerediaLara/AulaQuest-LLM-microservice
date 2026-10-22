package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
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
    assertThat(LlmErrorCode.LLM_COURSE_COHORT_NOT_FOUND.status()).isEqualTo(HttpStatus.NOT_FOUND);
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

  @Test
  void calibrationPersistenceFailuresKeepTheirLegacyConflictAndValidationStatus() {
    assertThat(LlmErrorCode.CALIBRATION_OVERLAY_REVISION_CONFLICT.status())
        .isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.CALIBRATION_ACTIVATION_NOT_ACTIVE.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.CALIBRATION_BASELINE_NOT_FOUND.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.CALIBRATION_CALLER_NOT_FOUND.status()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.CALIBRATION_POLICY_VERSION_CONFLICT.status())
        .isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.CALIBRATION_RESOURCE_NOT_ELIGIBLE.status())
        .isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.LLM_INSTITUTIONAL_RESOURCES_NOT_PUBLISHED.status())
        .isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.LLM_INSTITUTIONAL_PROFILE_NOT_CONFIGURED.status())
        .isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.LLM_CALIBRATION_TARGET_NOT_SELECTED.status())
        .isEqualTo(HttpStatus.CONFLICT);
    assertThat(LlmErrorCode.LLM_CALIBRATION_POLICY_START_INVALID.status())
        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
  }

  @Test
  void calibrationApplicationFailuresKeepTheirLegacyConflictAndValidationStatus() {
    List.of(
            LlmErrorCode.CALIBRATION_RUN_NOT_FOUND,
            LlmErrorCode.CALIBRATION_RUN_TARGETS_MISSING,
            LlmErrorCode.CALIBRATION_CHALLENGE_NOT_ELIGIBLE,
            LlmErrorCode.CALIBRATION_REBASE_CONFLICT,
            LlmErrorCode.CALIBRATION_PRECONDITION_REQUIRED,
            LlmErrorCode.CALIBRATION_DRAFT_EXPIRED,
            LlmErrorCode.LLM_CALIBRATION_DRAFT_NOT_EDITABLE,
            LlmErrorCode.LLM_SHADOW_NO_ACTIVE_CALIBRATION)
        .forEach(code -> assertThat(code.status()).isEqualTo(HttpStatus.CONFLICT));
    List.of(
            LlmErrorCode.CALIBRATION_OVERLAY_INVALID,
            LlmErrorCode.CALIBRATION_OVERLAY_WEIGHT_INVALID,
            LlmErrorCode.CALIBRATION_OVERLAY_SKILL_INVALID,
            LlmErrorCode.CALIBRATION_GOLDEN_SET_NOT_AVAILABLE,
            LlmErrorCode.LLM_CALIBRATION_DRAFT_INCOMPLETE,
            LlmErrorCode.LLM_SHADOW_CANDIDATE_IS_ACTIVE)
        .forEach(code -> assertThat(code.status()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
  }

  @Test
  void rubricAuthoringFailuresKeepTheirLegacyConflictAndValidationStatus() {
    List.of(
            LlmErrorCode.LLM_RESOURCE_NOT_DRAFT,
            LlmErrorCode.LLM_VERSION_SOURCE_NOT_PUBLISHED,
            LlmErrorCode.LLM_RESOURCE_MODIFIED_DURING_PUBLISH,
            LlmErrorCode.LLM_RESOURCE_IN_USE)
        .forEach(code -> assertThat(code.status()).isEqualTo(HttpStatus.CONFLICT));
    List.of(
            LlmErrorCode.LLM_RUBRIC_DIMENSIONS_INVALID,
            LlmErrorCode.LLM_RUBRIC_WEIGHTS_INVALID,
            LlmErrorCode.LLM_RUBRIC_ANCHORS_INVALID,
            LlmErrorCode.LLM_RUBRIC_TEMPLATE_NOT_FOUND,
            LlmErrorCode.LLM_GOLDEN_SET_NOT_PUBLISHED,
            LlmErrorCode.LLM_GOLDEN_SET_REFERENCES_INCOMPLETE)
        .forEach(code -> assertThat(code.status()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
  }

  @Test
  void goldenSetOverlayPresetAndImportFailuresKeepTheirLegacyStatus() {
    List.of(
            LlmErrorCode.LLM_OVERLAY_NO_CUSTOM_DIMENSIONS,
            LlmErrorCode.LLM_GOLDEN_SET_BASE_NOT_PUBLISHED,
            LlmErrorCode.LLM_GOLDEN_SET_ALREADY_EXISTS,
            LlmErrorCode.LLM_IMPORT_ROW_NOT_EDITABLE,
            LlmErrorCode.LLM_IMPORT_BATCH_NOT_VALIDATABLE,
            LlmErrorCode.LLM_IMPORT_BATCH_NOT_READY)
        .forEach(code -> assertThat(code.status()).isEqualTo(HttpStatus.CONFLICT));
    List.of(
            LlmErrorCode.LLM_BASELINE_RUBRIC_NOT_FOUND,
            LlmErrorCode.LLM_BASELINE_RUBRIC_NOT_PUBLISHED,
            LlmErrorCode.LLM_PRESET_SOURCE_RUBRIC_INVALID,
            LlmErrorCode.LLM_RESOURCES_COURSE_MISMATCH)
        .forEach(code -> assertThat(code.status()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
  }

  @Test
  void modelAssignmentFailuresKeepTheirLegacyValidationStatus() {
    List.of(
            LlmErrorCode.LLM_DEPLOYMENT_NOT_FOUND,
            LlmErrorCode.LLM_DEPLOYMENT_DISABLED,
            LlmErrorCode.LLM_DEPLOYMENT_FOREIGN_SCOPE,
            LlmErrorCode.LLM_DEPLOYMENT_KIND_MISMATCH,
            LlmErrorCode.LLM_PROVIDER_NOT_INSTALLED,
            LlmErrorCode.LLM_FUNCTION_NOT_CUSTOMIZABLE,
            LlmErrorCode.LLM_CHAIN_SIZE_INVALID,
            LlmErrorCode.LLM_CHAIN_DUPLICATE,
            LlmErrorCode.LLM_CHAIN_PRIORITIES_INVALID,
            LlmErrorCode.LLM_CHAIN_PROVIDERS_NOT_DISTINCT,
            LlmErrorCode.LLM_CHAIN_BACKUPS_TUTOR_ONLY)
        .forEach(code -> assertThat(code.status()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
  }

  @Test
  void conversationSkillAndDraftStateConflictsKeepTheirLegacyConflictStatus() {
    List.of(
            LlmErrorCode.LLM_CONVERSATION_CLOSED,
            LlmErrorCode.LLM_SKILL_SOURCE_NOT_AVAILABLE,
            LlmErrorCode.LLM_DRAFT_NO_APPROVED_QUESTIONS)
        .forEach(code -> assertThat(code.status()).isEqualTo(HttpStatus.CONFLICT));
  }
}
