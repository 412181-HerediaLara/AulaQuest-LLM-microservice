package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Etapa 3 (3.3): consumo por dominio por HTTP, con Postgres real. */
@DisplayName("GET /api/llm/admin/consumption/domains")
class AiConsumptionControllerIT extends AbstractIntegrationIT {

  private static final String DOMAINS = "/api/llm/admin/consumption/domains";
  private static final Path EXAMPLES = Path.of("..", "docs", "contracts", "examples", "consumo-ia");
  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID COURSE_NO_AI = UUID.fromString("c0a80101-0000-4000-8000-000000000003");

  @BeforeEach
  void seed() {
    jdbc.update("delete from llm.ai_call_log");
    row("tutor", "m1", COURSE, true, "OK", 100, 50, "1.00000000", 100);
    row("tutor", "m1", COURSE, true, "OK", 100, 50, "1.00000000", 200);
    row("tutor", "m2", COURSE, true, "OK", 10, 10, "0.50000000", 300);
    row("tutor", "m2", COURSE, true, "PROVIDER_ERROR", 10, 0, "0", 400);
    row("evaluator", "m1", COURSE, true, "OK", 1000, 200, "3.33333333", 400);
    row("rag", "m1", COURSE_NO_AI, false, "OK", 30, 10, "4.00000000", 50);
  }

  private void row(
      String domain,
      String model,
      UUID course,
      boolean aiEnabled,
      String outcome,
      int in,
      int out,
      String cost,
      long latency) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, organization_id, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts) values (?, ?::uuid, 'TUTOR', 'acme', ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)",
        Timestamp.from(Instant.parse("2026-10-05T12:00:00Z")),
        TestOrganization.ID,
        model,
        domain,
        course,
        aiEnabled,
        in,
        out,
        new BigDecimal(cost),
        latency,
        outcome);
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header(
            "X-Service-Scopes", "llm.golden-set.manage llm.consumption.read llm.consumption.write")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN");
  }

  private MockHttpServletRequestBuilder october(String path) {
    return get(path).param("from", "2026-10-01").param("to", "2026-10-10");
  }

  private static List<String> keys(JsonNode node) {
    var names = new ArrayList<String>();
    node.fieldNames().forEachRemaining(names::add);
    return names.stream().sorted().toList();
  }

  private JsonNode example(String file) throws Exception {
    return json.readTree(Files.readString(EXAMPLES.resolve(file)));
  }

  @Test
  @DisplayName("CA1: los dominios salen ordenados por costo, con importes como cadena decimal")
  void domainsAreRankedByCostWithMoneyAsDecimalStrings() throws Exception {
    var result = mvc.perform(admin(october(DOMAINS))).andExpect(status().isOk());

    var body = body(result);
    assertThat(body.get("estimated").asBoolean()).isTrue();
    assertThat(body.get("include_non_ai").asBoolean()).isFalse();
    assertThat(body.get("period").get("from").asText()).isEqualTo("2026-10-01");
    assertThat(body.get("period").get("to").asText()).isEqualTo("2026-10-10");
    var items = body.get("items");
    assertThat(items).hasSize(2);
    assertThat(items.get(0).get("domain").asText()).isEqualTo("evaluator");
    assertThat(items.get(0).get("cost_usd").asText()).isEqualTo("3.3333");
    assertThat(items.get(0).get("cost_usd").isTextual()).isTrue();
    var tutor = items.get(1);
    assertThat(tutor.get("domain").asText()).isEqualTo("tutor");
    assertThat(tutor.get("calls").asInt()).isEqualTo(4);
    assertThat(tutor.get("tokens_in").asInt()).isEqualTo(220);
    assertThat(tutor.get("tokens_out").asInt()).isEqualTo(110);
    assertThat(tutor.get("cost_usd").asText()).isEqualTo("2.5000");
    assertThat(tutor.get("avg_cost_per_call_usd").asText()).isEqualTo("0.6250");
    assertThat(tutor.get("errors").asInt()).isEqualTo(1);
    assertThat(tutor.get("error_rate_pct").asText()).isEqualTo("25.00");
  }

  @Test
  @DisplayName("Escenario 3: el curso sin IA no suma por defecto y aparece con include_non_ai=true")
  void coursesWithoutAiOnlyAppearWhenAsked() throws Exception {
    var withIt = body(mvc.perform(admin(october(DOMAINS).param("include_non_ai", "true"))).andExpect(status().isOk()));

    assertThat(withIt.get("include_non_ai").asBoolean()).isTrue();
    assertThat(withIt.get("items").get(0).get("domain").asText()).isEqualTo("rag");
    assertThat(withIt.get("items")).hasSize(3);
  }

  @Test
  @DisplayName("CA2: el detalle trae modelos, latencia p50 y p95, costo promedio y errores")
  void domainDetailHasModelsLatencyAverageAndErrors() throws Exception {
    var body = body(mvc.perform(admin(october(DOMAINS + "/tutor"))).andExpect(status().isOk()));

    assertThat(body.get("domain").asText()).isEqualTo("tutor");
    assertThat(body.get("calls").asInt()).isEqualTo(4);
    assertThat(body.get("avg_cost_per_call_usd").asText()).isEqualTo("0.6250");
    assertThat(body.get("errors").asInt()).isEqualTo(1);
    assertThat(body.get("latency_ms").get("p50").asInt()).isEqualTo(250);
    assertThat(body.get("latency_ms").get("p95").asInt()).isEqualTo(385);
    var models = body.get("models");
    assertThat(models).hasSize(2);
    assertThat(models.get(0).get("provider_key").asText()).isEqualTo("acme");
    assertThat(models.get(0).get("model").asText()).isEqualTo("m1");
    assertThat(models.get(0).get("cost_usd").asText()).isEqualTo("2.0000");
    assertThat(models.get(1).get("errors").asInt()).isEqualTo(1);
  }

  @Test
  @DisplayName("Un dominio valido sin llamadas en el rango responde 200 con ceros")
  void aKnownDomainWithoutCallsAnswersZeros() throws Exception {
    var body = body(mvc.perform(admin(october(DOMAINS + "/generator"))).andExpect(status().isOk()));

    assertThat(body.get("calls").asInt()).isZero();
    assertThat(body.get("cost_usd").asText()).isEqualTo("0.0000");
    assertThat(body.get("error_rate_pct").asText()).isEqualTo("0.00");
    assertThat(body.get("models")).isEmpty();
  }

  @Test
  @DisplayName("La respuesta tiene los mismos campos que los ejemplos del contrato")
  void responsesMatchTheShapeOfTheContractExamples() throws Exception {
    var list = body(mvc.perform(admin(october(DOMAINS))).andExpect(status().isOk()));
    var detail = body(mvc.perform(admin(october(DOMAINS + "/tutor"))).andExpect(status().isOk()));

    var listExample = example("domains.json");
    var detailExample = example("domain-detail-tutor.json");
    assertThat(keys(list)).isEqualTo(keys(listExample));
    assertThat(keys(list.get("items").get(0))).isEqualTo(keys(listExample.get("items").get(0)));
    assertThat(keys(list.get("period"))).isEqualTo(keys(listExample.get("period")));
    assertThat(keys(detail)).isEqualTo(keys(detailExample));
    assertThat(keys(detail.get("latency_ms"))).isEqualTo(keys(detailExample.get("latency_ms")));
    assertThat(keys(detail.get("models").get(0))).isEqualTo(keys(detailExample.get("models").get(0)));
  }

  @Test
  @DisplayName("CA5: la respuesta no trae alumnos, cursos ni texto")
  void theResponseCarriesNoUserCourseOrContent() throws Exception {
    var text =
        mvc.perform(admin(october(DOMAINS + "/tutor")))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(text)
        .doesNotContain(COURSE.toString())
        .doesNotContain("user_id")
        .doesNotContain("course")
        .doesNotContain("prompt");
  }

  @Test
  @DisplayName("Un rol distinto de ADMIN recibe 403 en la lista y en el detalle")
  void nonAdminRolesAreForbidden() throws Exception {
    for (String path : List.of(DOMAINS, DOMAINS + "/tutor")) {
      mvc.perform(asTeacher(october(path), UUID.randomUUID()))
          .andExpect(status().isForbidden())
          .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }
    var problem = body(mvc.perform(asTeacher(october(DOMAINS), UUID.randomUUID())).andExpect(status().isForbidden()));
    assertThat(problem.get("type").asText()).isEqualTo("urn:tpi:llm:problem:forbidden");
    assertThat(problem.get("error").asText()).isEqualTo("forbidden");
  }

  @Test
  @DisplayName("Sin identidad la consulta se rechaza y no devuelve datos")
  void withoutIdentityTheQueryIsRejected() throws Exception {
    var text = mvc.perform(october(DOMAINS)).andReturn().getResponse();

    assertThat(text.getStatus()).isIn(401, 403);
    assertThat(text.getContentAsString()).doesNotContain("evaluator");
  }

  @Test
  @DisplayName("CA6: parametros invalidos responden 422 RFC 7807 con el nombre del parametro")
  void invalidParametersAre422WithTheParameterName() throws Exception {
    var nonAi =
        body(
            mvc.perform(admin(october(DOMAINS).param("include_non_ai", "si")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)));
    var inverted =
        body(
            mvc.perform(admin(get(DOMAINS).param("from", "2026-10-10").param("to", "2026-10-01")))
                .andExpect(status().isUnprocessableEntity()));
    var badDate =
        body(
            mvc.perform(admin(get(DOMAINS + "/tutor").param("to", "2026-13-40")))
                .andExpect(status().isUnprocessableEntity()));

    assertThat(nonAi.get("type").asText()).isEqualTo("urn:tpi:llm:problem:invalid-parameter");
    assertThat(nonAi.get("error").asText()).isEqualTo("invalid_parameter");
    assertThat(nonAi.get("parameter").asText()).isEqualTo("include_non_ai");
    assertThat(nonAi.get("instance").asText()).isEqualTo(DOMAINS);
    assertThat(inverted.get("parameter").asText()).isEqualTo("from");
    assertThat(badDate.get("parameter").asText()).isEqualTo("to");
  }

  @Test
  @DisplayName("CA6: un dominio inexistente responde 404 RFC 7807")
  void anUnknownDomainIs404() throws Exception {
    var problem =
        body(
            mvc.perform(admin(october(DOMAINS + "/crypto_mining")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)));

    assertThat(problem.get("type").asText()).isEqualTo("urn:tpi:llm:problem:not-found");
    assertThat(problem.get("error").asText()).isEqualTo("not_found");
  }

  @Test
  @DisplayName("El X-Request-Id de la consulta vuelve en la respuesta")
  void theRequestIdIsReturned() throws Exception {
    var response =
        mvc.perform(admin(october(DOMAINS)).header("X-Request-Id", "req-consumo-77"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse();

    assertThat(response.getHeader("X-Request-Id")).isEqualTo("req-consumo-77");
  }
}
