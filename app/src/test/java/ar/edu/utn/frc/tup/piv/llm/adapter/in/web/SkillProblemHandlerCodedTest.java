package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.skill.SkillManagementService.SkillForbiddenException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class SkillProblemHandlerCodedTest {

  private final SkillProblemHandler handler = new SkillProblemHandler();
  private final MockHttpServletRequest request = new MockHttpServletRequest();

  @Test
  void codedFailuresMapToTheSameSkillCodesAsTheirStatusEquivalents() {
    var forbidden = handler.coded(LlmErrorCode.FORBIDDEN.exception("sin rol"), request);
    var unavailable =
        handler.coded(LlmErrorCode.SERVICE_UNAVAILABLE.exception("courses caído"), request);
    var unauthorized = handler.coded(LlmErrorCode.UNAUTHENTICATED.exception("sin sesión"), request);

    assertThat(forbidden.getStatus()).isEqualTo(403);
    assertThat(forbidden.getProperties()).containsEntry("code", "SKILL_FORBIDDEN");
    assertThat(unavailable.getStatus()).isEqualTo(503);
    assertThat(unavailable.getProperties()).containsEntry("code", "SKILL_DEPENDENCY_FAILURE");
    assertThat(unauthorized.getStatus()).isEqualTo(401);
    assertThat(unauthorized.getProperties()).containsEntry("code", "SKILL_REQUEST_INVALID");
  }

  @Test
  void forbiddenWrappingCodedCausePropagatesParamsReason() {
    var cause = LlmErrorCode.FORBIDDEN.exception("sin rol", Map.of("reason", "NO_COHORT_ROLE"));
    var wrapped = new SkillForbiddenException("SKILL_FORBIDDEN", cause);

    var viaWrapper = handler.forbidden(wrapped, request);
    var viaCoded = handler.coded(cause, request);

    assertThat(viaWrapper.getProperties()).containsEntry("code", "SKILL_FORBIDDEN")
        .containsEntry("params", Map.of("reason", "NO_COHORT_ROLE"));
    assertThat(viaCoded.getProperties())
        .containsEntry("params", Map.of("reason", "NO_COHORT_ROLE"));
  }

  @Test
  void forbiddenWithoutCodedCauseHasEmptyParams() {
    var plain = new SkillForbiddenException("SKILL_FORBIDDEN");

    assertThat(handler.forbidden(plain, request).getProperties()).containsEntry("params", Map.of());
  }

  @Test
  void forbiddenExposesOnlyReasonAndCourseIdFromParams() {
    var cause = LlmErrorCode.FORBIDDEN.exception("sin rol",
        Map.of("reason", "NO_COHORT_ROLE", "courseId", "c-1", "dependency", "courses"));

    assertThat(handler.coded(cause, request).getProperties())
        .containsEntry("params", Map.of("reason", "NO_COHORT_ROLE", "courseId", "c-1"));
  }
}
