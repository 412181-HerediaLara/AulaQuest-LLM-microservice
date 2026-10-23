package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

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
}
