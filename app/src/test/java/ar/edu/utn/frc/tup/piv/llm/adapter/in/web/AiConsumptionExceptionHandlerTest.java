package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UnknownConsumptionDomainException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

class AiConsumptionExceptionHandlerTest {

  private final AiConsumptionExceptionHandler handler = new AiConsumptionExceptionHandler();
  private final MockHttpServletRequest request =
      new MockHttpServletRequest("GET", "/api/llm/admin/consumption/domains");

  @Test
  void anInvalidParameterIs422NamingTheParameter() {
    var problem =
        handler.invalidParameter(
            new InvalidConsumptionParameterException("include_non_ai", "include_non_ai debe ser true o false"),
            request);

    assertThat(problem.getStatus()).isEqualTo(422);
    assertThat(problem.getType().toString()).isEqualTo("urn:tpi:llm:problem:invalid-parameter");
    assertThat(problem.getProperties()).containsEntry("error", "invalid_parameter");
    assertThat(problem.getProperties()).containsEntry("parameter", "include_non_ai");
    assertThat(problem.getInstance().toString()).isEqualTo("/api/llm/admin/consumption/domains");
  }

  @Test
  void anUnknownDomainIs404() {
    var problem = handler.unknownDomain(new UnknownConsumptionDomainException("x", null), request);

    assertThat(problem.getStatus()).isEqualTo(404);
    assertThat(problem.getType().toString()).isEqualTo("urn:tpi:llm:problem:not-found");
    assertThat(problem.getProperties()).containsEntry("error", "not_found");
  }

  @Test
  void aMissingRoleIs403AndAMissingIdentityIs401() {
    var forbidden = handler.status(new ResponseStatusException(HttpStatus.FORBIDDEN, "Requiere rol ADMIN"), request);
    var unauthorized =
        handler.status(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Falta el permiso"), request);

    assertThat(forbidden.getStatus()).isEqualTo(403);
    assertThat(forbidden.getType().toString()).isEqualTo("urn:tpi:llm:problem:forbidden");
    assertThat(forbidden.getProperties()).containsEntry("error", "forbidden");
    assertThat(unauthorized.getStatus()).isEqualTo(401);
    assertThat(unauthorized.getProperties()).containsEntry("error", "unauthorized");
  }

  @Test
  void codedAuthorizationFailuresGetTheSameProblemsAsTheirStatusEquivalents() {
    var forbidden = handler.coded(LlmErrorCode.FORBIDDEN.exception("Requiere rol ADMIN"), request);
    var unauthorized =
        handler.coded(LlmErrorCode.UNAUTHENTICATED.exception("Falta el permiso"), request);

    assertThat(forbidden.getStatus()).isEqualTo(403);
    assertThat(forbidden.getType().toString()).isEqualTo("urn:tpi:llm:problem:forbidden");
    assertThat(forbidden.getProperties()).containsEntry("code", "FORBIDDEN");
    assertThat(unauthorized.getStatus()).isEqualTo(401);
    assertThat(unauthorized.getProperties()).containsEntry("error", "unauthorized");
  }

  @Test
  void otherCodedFailuresKeepTheirCodeAndParamsInsteadOfBeingRethrown() {
    var problem =
        handler.coded(
            LlmErrorCode.LLM_CONSUMPTION_DOMAIN_UNKNOWN.exception("x", java.util.Map.of("domain", "d")),
            request);

    assertThat(problem.getStatus()).isEqualTo(404);
    assertThat(problem.getProperties())
        .containsEntry("code", "LLM_CONSUMPTION_DOMAIN_UNKNOWN")
        .containsEntry("params", java.util.Map.of("domain", "d"));
  }

  @Test
  void anyOtherStatusIsNotMislabeledAsUnauthenticated() {
    var other = new ResponseStatusException(HttpStatus.BAD_GATEWAY, "otro estado");

    assertThatThrownBy(() -> handler.status(other, request)).isSameAs(other);
  }

  @Test
  void aDatabaseFailureIs503WithoutInternalDetailsAndWithARetryHint() {
    var problem =
        handler.dependencyUnavailable(
            new DataAccessResourceFailureException("connection refused to jdbc:postgresql://secret-host"),
            request);

    assertThat(problem.getStatus()).isEqualTo(503);
    assertThat(problem.getType().toString()).isEqualTo("urn:tpi:llm:problem:dependency-unavailable");
    assertThat(problem.getProperties()).containsEntry("error", "dependency_unavailable");
    assertThat(problem.getProperties()).containsEntry("retry_after", 30);
    assertThat(problem.getDetail()).doesNotContain("secret-host").doesNotContain("jdbc");
  }

  @Test
  void aCreditTopUpOverThePoolReportsAWritableMaximum() {
    var topUp = new MockHttpServletRequest("POST", "/api/llm/courses/c/ai-budget/students/s/top-ups/credits");

    var problem = handler.budgetExceeded(new BudgetExceededException(new BigDecimal("0.39995000")), topUp);

    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getProperties()).containsEntry("available_credits", "39990");
    assertThat(problem.getProperties()).doesNotContainKey("available_usd");
  }
}
