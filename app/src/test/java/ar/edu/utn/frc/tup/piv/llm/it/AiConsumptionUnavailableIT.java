package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Etapa 3 (3.8): con el registro de llamadas caido, los endpoints responden 503. */
@DisplayName("Consumo de IA: dependencia no disponible")
// The mock bean gives this class its own context: closing it keeps the shared Postgres under
// max_connections for the ITs that run after this one.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AiConsumptionUnavailableIT extends AbstractIntegrationIT {

  private static final String BASE = "/api/llm/admin/consumption";
  private static final String REQUEST_ID = "req-503-3-8";
  private static final String DRIVER_DETAIL = "FATAL: the connection to host db-interno:5432 was lost";

  @MockitoBean private AiConsumptionQueryPort queries;

  @BeforeEach
  void downRegistry() {
    var failure = new DataAccessResourceFailureException(DRIVER_DETAIL);
    when(queries.totals(any())).thenThrow(failure);
    when(queries.byDomain(any())).thenThrow(failure);
    when(queries.byModel(any(), any())).thenThrow(failure);
    when(queries.latency(any(), any())).thenThrow(failure);
    when(queries.timeseries(any())).thenThrow(failure);
    when(queries.consumedByProvider(anyBoolean())).thenThrow(failure);
    when(queries.consumedByCredentialSince(any(), any(), anyBoolean())).thenThrow(failure);
    when(queries.consumedWithoutCredential(anyBoolean())).thenThrow(failure);
    when(queries.userCandidateCourses(any())).thenThrow(failure);
    jdbc.update("delete from llm.ai_provider_funds");
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.golden-set.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN")
        .header("X-Request-Id", REQUEST_ID);
  }

  private void assertUnavailable(MockHttpServletResponse response, String instance) throws Exception {
    assertThat(response.getStatus()).isEqualTo(503);
    assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    var problem = json.readTree(response.getContentAsString());
    assertThat(problem.get("type").asText()).isEqualTo("urn:tpi:llm:problem:dependency-unavailable");
    assertThat(problem.get("error").asText()).isEqualTo("dependency_unavailable");
    assertThat(problem.get("status").asInt()).isEqualTo(503);
    assertThat(problem.get("instance").asText()).isEqualTo(instance);
    assertThat(problem.get("retry_after").asInt()).isEqualTo(30);
    assertThat(response.getHeader("X-Request-Id")).isEqualTo(REQUEST_ID);
    assertThat(response.getContentAsString())
        .doesNotContain("db-interno")
        .doesNotContain("FATAL")
        .doesNotContain("Exception");
  }

  @Test
  @DisplayName("Las lecturas responden 503 RFC 7807 sin detalles internos")
  void readsAnswer503WithoutInternals() throws Exception {
    for (String path :
        List.of(
            "/summary",
            "/providers",
            "/domains",
            "/domains/tutor",
            "/timeseries?granularity=day",
            "/users?role=STUDENT")) {
      var response = mvc.perform(admin(get(BASE + path))).andReturn().getResponse();

      assertUnavailable(response, BASE + path.replaceFirst("[?].*", ""));
    }
  }

  @Test
  @DisplayName("El PUT de fondos responde 503, no guarda nada y libera la clave de idempotencia")
  void declaringFundsAnswers503AndReleasesTheKey() throws Exception {
    var key = UUID.randomUUID();
    var request =
        admin(put(BASE + "/providers/acme/funds"))
            .header("Idempotency-Key", key.toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"amount_usd\":\"5\",\"reason\":\"alta\"}");

    var response = mvc.perform(request).andReturn().getResponse();

    assertUnavailable(response, BASE + "/providers/acme/funds");
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_provider_funds", Integer.class)).isZero();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.idempotency_requests where idempotency_key = ?",
                Integer.class,
                key))
        .isZero();
  }
}
