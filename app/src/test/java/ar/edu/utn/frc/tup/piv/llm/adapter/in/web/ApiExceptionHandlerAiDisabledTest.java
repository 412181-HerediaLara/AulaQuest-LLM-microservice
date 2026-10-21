package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * AC-4: 409 AI_DISABLED con type, code, error y course_cohort_id.
 * El cuerpo no contiene NO_AI ni UNKNOWN.
 */
class ApiExceptionHandlerAiDisabledTest {

  private final ApiExceptionHandler handler = new ApiExceptionHandler();
  private final MockHttpServletRequest request = new MockHttpServletRequest();

  ApiExceptionHandlerAiDisabledTest() {
    request.addHeader("X-Request-Id", "req-ai-disabled");
    request.addHeader("traceparent", "00-trace-ai-disabled-01");
  }

  @Test
  void devuelve409ConCamposDelContrato() {
    UUID cohortId = UUID.randomUUID();
    CourseAiDisabledException ex =
        new CourseAiDisabledException(cohortId, AiCallDomain.GENERATOR);

    ProblemDetail p = handler.courseAiDisabled(ex, request);

    assertThat(p.getStatus()).isEqualTo(409);
    assertThat(p.getType().toString())
        .isEqualTo("urn:tpi:llm:problem:ai-disabled");
    assertThat(p.getTitle()).isEqualTo("AI disabled");
    assertThat(p.getDetail()).isEqualTo("Este curso no usa IA.");
    assertThat(p.getProperties())
        .containsEntry("code", "LLM_AI_DISABLED")
        .containsEntry("error", "ai_disabled")
        .containsEntry("course_cohort_id", cohortId.toString())
        .containsEntry("request_id", "req-ai-disabled")
        .containsEntry("traceparent", "00-trace-ai-disabled-01");
  }

  @Test
  void elCuerpoNoMencionaModoInterno() {
    UUID cohortId = UUID.randomUUID();

    ProblemDetail conNoAi =
        handler.courseAiDisabled(new CourseAiDisabledException(cohortId, AiCallDomain.TUTOR), request);
    ProblemDetail conUnknown =
        handler.courseAiDisabled(new CourseAiDisabledException(cohortId, AiCallDomain.RAG), request);

    // Nunca expone NO_AI ni UNKNOWN en ningún campo
    assertThat(conNoAi.getProperties().toString())
        .doesNotContain("NO_AI").doesNotContain("UNKNOWN");
    assertThat(conUnknown.getProperties().toString())
        .doesNotContain("NO_AI").doesNotContain("UNKNOWN");
    assertThat(String.valueOf(conNoAi.getDetail()))
        .doesNotContain("NO_AI").doesNotContain("UNKNOWN");
  }

  @Test
  void incluyeErrorAiDisabledParaElGenerador() {
    UUID cohortId = UUID.randomUUID();
    CourseAiDisabledException ex =
        new CourseAiDisabledException(cohortId, AiCallDomain.GENERATOR);

    ProblemDetail p = handler.courseAiDisabled(ex, request);

    // El front del generador decide por el campo "error"
    assertThat(p.getProperties()).containsEntry("error", "ai_disabled");
  }

  @Test
  void incluyeCourseCohortIdEnSnakeCase() {
    UUID cohortId = UUID.fromString("0776184b-0000-0000-0000-000000000001");
    CourseAiDisabledException ex =
        new CourseAiDisabledException(cohortId, AiCallDomain.PLATFORM);

    ProblemDetail p = handler.courseAiDisabled(ex, request);

    assertThat(p.getProperties()).containsKey("course_cohort_id");
    assertThat(p.getProperties().get("course_cohort_id").toString())
        .isEqualTo("0776184b-0000-0000-0000-000000000001");
  }

  @Test
  void propagaRequestIdYTraceparent() {
    UUID cohortId = UUID.randomUUID();
    CourseAiDisabledException ex =
        new CourseAiDisabledException(cohortId, AiCallDomain.TUTOR);

    ProblemDetail p = handler.courseAiDisabled(ex, request);

    assertThat(p.getProperties())
        .containsEntry("request_id", "req-ai-disabled")
        .containsEntry("traceparent", "00-trace-ai-disabled-01");
  }
}
