package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Etapa 3 (3.8): seguridad y errores de los seis endpoints de consumo. */
@DisplayName("Consumo de IA: errores y seguridad")
class AiConsumptionErrorsIT extends AbstractIntegrationIT {

  private static final String BASE = "/api/llm/admin/consumption";
  private static final String TRACEPARENT = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01";
  private static final String REQUEST_ID = "req-errores-3-8";
  private static final String BODY = "{\"amount_usd\":\"5\",\"reason\":\"alta\"}";

  private static final List<Function<String, MockHttpServletRequestBuilder>> ENDPOINTS =
      List.of(
          path -> get(BASE + "/summary"),
          path -> get(BASE + "/providers"),
          path -> put(BASE + "/providers/acme/funds")
              .header("Idempotency-Key", UUID.randomUUID().toString())
              .contentType(MediaType.APPLICATION_JSON)
              .content(BODY),
          path -> get(BASE + "/domains"),
          path -> get(BASE + "/domains/tutor"),
          path -> get(BASE + "/timeseries"),
          path -> get(BASE + "/users").param("role", "STUDENT"));

  @BeforeEach
  void seed() {
    jdbc.update("delete from llm.ai_call_log");
    jdbc.update("delete from llm.ai_provider_funds");
    usage("acme", TestOrganization.ID);
  }

  private void usage(String provider, UUID organization) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain, cost_usd,"
            + " input_tokens, output_tokens, latency_ms, outcome, attempts, organization_id)"
            + " values (now(), 'TUTOR', ?, 'm1', 'tutor', 1.5, 10, 5, 100, 'OK', 1, ?)",
        provider,
        organization);
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.golden-set.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN")
        .header("traceparent", TRACEPARENT)
        .header("X-Request-Id", REQUEST_ID);
  }

  private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request).andReturn().getResponse();
  }

  private int fundsRows() {
    return jdbc.queryForObject("select count(*) from llm.ai_provider_funds", Integer.class);
  }

  @Test
  @DisplayName("Sin identidad los seis endpoints responden 401 RFC 7807 y no devuelven datos")
  void withoutIdentityEveryEndpointIs401() throws Exception {
    for (var endpoint : ENDPOINTS) {
      var response =
          call(endpoint.apply("").header("traceparent", TRACEPARENT).header("X-Request-Id", REQUEST_ID));

      assertThat(response.getStatus()).isEqualTo(401);
      assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
      var problem = json.readTree(response.getContentAsString());
      assertThat(problem.get("status").asInt()).isEqualTo(401);
      assertThat(problem.get("title").asText()).isEqualTo("No autenticado");
      assertThat(problem.get("instance").asText()).startsWith(BASE);
      assertThat(response.getContentAsString()).doesNotContain("cost_usd").doesNotContain("items");
      assertThat(response.getHeader("X-Request-Id")).isEqualTo(REQUEST_ID);
    }
    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("Un docente recibe 403 RFC 7807 con type y error en los seis endpoints")
  void aTeacherIsForbiddenEverywhere() throws Exception {
    for (var endpoint : ENDPOINTS) {
      var response =
          call(
              asTeacher(endpoint.apply(""), UUID.randomUUID())
                  .header("traceparent", TRACEPARENT)
                  .header("X-Request-Id", REQUEST_ID));

      assertThat(response.getStatus()).isEqualTo(403);
      assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
      var problem = json.readTree(response.getContentAsString());
      assertThat(problem.get("type").asText()).isEqualTo("urn:tpi:llm:problem:forbidden");
      assertThat(problem.get("error").asText()).isEqualTo("forbidden");
      assertThat(problem.get("status").asInt()).isEqualTo(403);
      assertThat(response.getContentAsString()).doesNotContain("cost_usd").doesNotContain("items");
      assertThat(response.getHeader("X-Request-Id")).isEqualTo(REQUEST_ID);
    }
    assertThat(fundsRows()).isZero();
  }

  private static MockHttpServletRequestBuilder gatewayUser(
      MockHttpServletRequestBuilder request, UUID userId, String roles) {
    return request
        .header("X-Principal-Type", "user")
        .header("X-User-Id", userId.toString())
        .header("X-User-Roles", roles)
        .header("traceparent", TRACEPARENT)
        .header("X-Request-Id", REQUEST_ID);
  }

  @Test
  @DisplayName("Un usuario ADMIN con su sesion del Gateway lee y carga fondos en los siete endpoints")
  void anAdminUserFromTheGatewayReachesEveryEndpoint() throws Exception {
    UUID adminUser = UUID.randomUUID();
    for (var endpoint : ENDPOINTS) {
      var response = call(gatewayUser(endpoint.apply(""), adminUser, "ADMIN"));

      // La serie sin granularity responde 422: paso la autorizacion y valido el pedido.
      assertThat(response.getStatus()).as(response.getContentAsString()).isIn(200, 422);
    }
    assertThat(
            jdbc.queryForObject(
                "select created_by from llm.ai_provider_funds where provider_key = 'acme'", UUID.class))
        .isEqualTo(adminUser);
  }

  @Test
  @DisplayName("Un usuario sin ADMIN con su sesion del Gateway recibe 403 y no carga fondos")
  void aNonAdminUserFromTheGatewayIsForbidden() throws Exception {
    for (String roles : List.of("STUDENT", "PROFESSOR", "GESTOR")) {
      for (var endpoint : ENDPOINTS) {
        var response = call(gatewayUser(endpoint.apply(""), UUID.randomUUID(), roles));

        assertThat(response.getStatus()).isEqualTo(403);
        var problem = json.readTree(response.getContentAsString());
        assertThat(problem.get("error").asText()).isEqualTo("forbidden");
        assertThat(response.getContentAsString()).doesNotContain("cost_usd").doesNotContain("items");
      }
    }
    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("Un servicio sin el scope del grupo no accede a ningun endpoint")
  void aServiceWithoutTheScopeIsRejected() throws Exception {
    for (var endpoint : ENDPOINTS) {
      var response =
          call(
              endpoint
                  .apply("")
                  .header("X-Principal-Type", "service")
                  .header("X-Service-Id", "backoffice-service")
                  .header("X-Service-Scopes", "llm.tutor.interact")
                  .header("X-Delegated-User", TEACHER.toString())
                  .header("X-Actor-Id", TEACHER.toString())
                  .header("X-User-Roles", "ADMIN"));

      assertThat(response.getStatus()).isIn(401, 403);
      assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
      assertThat(response.getContentAsString()).doesNotContain("cost_usd").doesNotContain("items");
    }
    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("Los errores 404 y 422 devuelven type, error, instance y el X-Request-Id")
  void clientErrorsCarryTypeErrorInstanceAndRequestId() throws Exception {
    var unknownDomain = call(admin(get(BASE + "/domains/crypto_mining")));
    var badParameter = call(admin(get(BASE + "/summary").param("include_non_ai", "si")));
    var unknownProvider =
        call(
            admin(put(BASE + "/providers/nadie/funds"))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY));
    var badAmount =
        call(
            admin(put(BASE + "/providers/acme/funds"))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount_usd\":\"-1\",\"reason\":\"alta\"}"));

    assertProblem(unknownDomain, 404, "not-found", "not_found", BASE + "/domains/crypto_mining");
    assertProblem(badParameter, 422, "invalid-parameter", "invalid_parameter", BASE + "/summary");
    assertProblem(unknownProvider, 404, "not-found", "not_found", BASE + "/providers/nadie/funds");
    assertProblem(badAmount, 422, "invalid-amount", "invalid_amount", BASE + "/providers/acme/funds");
    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("Un proveedor que solo usa otra organización es desconocido y no recibe fondos")
  void aProviderUsedOnlyByAnotherOrganizationIsUnknown() throws Exception {
    usage("ajeno", UUID.randomUUID());

    var response =
        call(
            admin(put(BASE + "/providers/ajeno/funds"))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY));

    assertProblem(response, 404, "not-found", "not_found", BASE + "/providers/ajeno/funds");
    assertThat(fundsRows()).isZero();
  }

  private void assertProblem(
      MockHttpServletResponse response, int status, String slug, String error, String instance)
      throws Exception {
    assertThat(response.getStatus()).isEqualTo(status);
    assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    var problem = json.readTree(response.getContentAsString());
    assertThat(problem.get("type").asText()).isEqualTo("urn:tpi:llm:problem:" + slug);
    assertThat(problem.get("error").asText()).isEqualTo(error);
    assertThat(problem.get("status").asInt()).isEqualTo(status);
    assertThat(problem.get("instance").asText()).isEqualTo(instance);
    assertThat(response.getHeader("X-Request-Id")).isEqualTo(REQUEST_ID);
    assertThat(response.getContentAsString()).doesNotContain("Exception").doesNotContain("at ar.edu");
  }

  @Test
  @DisplayName("Un cuerpo ilegible o un campo ausente en el PUT no guarda nada")
  void anUnreadableBodyIsRejectedWithoutSaving() throws Exception {
    var notJson =
        call(
            admin(put(BASE + "/providers/acme/funds"))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{no es json"));
    var missingAmount =
        call(
            admin(put(BASE + "/providers/acme/funds"))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"alta\"}"));

    assertThat(notJson.getStatus()).isBetween(400, 422);
    assertThat(missingAmount.getStatus()).isEqualTo(422);
    assertThat(missingAmount.getContentAsString()).contains("invalid_amount");
    assertThat(fundsRows()).isZero();
  }

  @Test
  @DisplayName("La carga audita el traceparent y el X-Request-Id recibidos")
  void theFundsAuditKeepsTheTraceContext() throws Exception {
    var response =
        call(
            admin(put(BASE + "/providers/acme/funds"))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getHeader("X-Request-Id")).isEqualTo(REQUEST_ID);
    var audit =
        jdbc.queryForMap(
            "select request_id, traceparent from llm.audit_events where action ="
                + " 'consumption.provider-funds.declared' and resource_id = (select id from"
                + " llm.ai_provider_funds)");
    assertThat(audit.get("request_id")).isEqualTo(REQUEST_ID);
    assertThat(audit.get("traceparent")).isEqualTo(TRACEPARENT);
  }

  @Test
  @DisplayName("La respuesta de error no filtra prompts, claves ni datos de otros cursos")
  void errorResponsesLeakNothingSensitive() throws Exception {
    var texts =
        List.of(
            call(admin(get(BASE + "/domains/crypto_mining"))).getContentAsString(),
            call(admin(get(BASE + "/timeseries").param("granularity", "year"))).getContentAsString(),
            call(get(BASE + "/summary")).getContentAsString());

    for (String text : texts) {
      assertThat(text).doesNotContainIgnoringCase("prompt").doesNotContainIgnoringCase("api_key")
          .doesNotContain("GROQ").doesNotContain("secret");
    }
  }
}
