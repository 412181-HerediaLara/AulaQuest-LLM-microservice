package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Etapa 3 (3.4): evolucion del consumo por HTTP, con Postgres real. */
@DisplayName("GET /api/llm/admin/consumption/timeseries")
class AiTimeseriesControllerIT extends AbstractIntegrationIT {

  private static final String SERIES = "/api/llm/admin/consumption/timeseries";
  private static final Path EXAMPLES = Path.of("..", "docs", "contracts", "examples", "consumo-ia");
  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");

  @BeforeEach
  void seed() {
    ownCourse(COURSE);
    jdbc.update("delete from llm.ai_call_log");
    row("tutor", "2026-08-10T12:00:00Z", "1.50000000");
    row("tutor", "2026-10-05T12:00:00Z", "2.00000000");
    row("evaluator", "2026-10-06T12:00:00Z", "1.00000000");
  }

  private void row(String domain, String at, String cost) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts) values (?, 'TUTOR', 'acme', 'm1', ?, ?, true, 100, 40, ?, 1, 'OK', 1)",
        Timestamp.from(Instant.parse(at)),
        domain,
        COURSE,
        new BigDecimal(cost));
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.golden-set.manage")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN");
  }

  private MockHttpServletRequestBuilder series(String granularity, String from, String to) {
    return get(SERIES).param("granularity", granularity).param("from", from).param("to", to);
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
  @DisplayName("Escenario 1: por mes, sin huecos: el mes sin consumo aparece con cero")
  void monthlySeriesHasNoGaps() throws Exception {
    var body = body(mvc.perform(admin(series("month", "2026-08-01", "2026-10-10"))).andExpect(status().isOk()));

    assertThat(body.get("granularity").asText()).isEqualTo("month");
    assertThat(body.get("timezone").asText()).isEqualTo("UTC");
    assertThat(body.get("estimated").asBoolean()).isTrue();
    var points = body.get("points");
    assertThat(points).hasSize(3);
    assertThat(points.get(0).get("period_start").asText()).isEqualTo("2026-08-01");
    assertThat(points.get(0).get("period_end").asText()).isEqualTo("2026-08-31");
    assertThat(points.get(0).get("cost_usd").asText()).isEqualTo("1.5000");
    assertThat(points.get(0).get("calls").asInt()).isEqualTo(1);
    assertThat(points.get(1).get("period_start").asText()).isEqualTo("2026-09-01");
    assertThat(points.get(1).get("cost_usd").asText()).isEqualTo("0.0000");
    assertThat(points.get(1).get("calls").asInt()).isZero();
    assertThat(points.get(2).get("cost_usd").asText()).isEqualTo("3.0000");
    assertThat(points.get(2).get("tokens_in").asInt()).isEqualTo(200);
  }

  @Test
  @DisplayName("CA1: se puede acotar a un dominio y la respuesta lo informa")
  void aSeriesCanBeNarrowedToADomain() throws Exception {
    var body =
        body(mvc.perform(admin(series("month", "2026-08-01", "2026-10-10").param("domain", "tutor")))
            .andExpect(status().isOk()));

    assertThat(body.get("domain").asText()).isEqualTo("tutor");
    assertThat(body.get("points").get(2).get("cost_usd").asText()).isEqualTo("2.0000");
  }

  @Test
  @DisplayName("Sin dominio, el campo domain viaja igual, con valor nulo, como en el contrato")
  void theDomainFieldIsPresentAndNullWhenNotNarrowed() throws Exception {
    var body = body(mvc.perform(admin(series("week", "2026-10-05", "2026-10-11"))).andExpect(status().isOk()));

    assertThat(body.has("domain")).isTrue();
    assertThat(body.get("domain").isNull()).isTrue();
  }

  @Test
  @DisplayName("CA2: la semana empieza el lunes y termina el domingo")
  void weeksStartOnMonday() throws Exception {
    var body = body(mvc.perform(admin(series("week", "2026-10-01", "2026-10-10"))).andExpect(status().isOk()));

    var points = body.get("points");
    assertThat(points).hasSize(2);
    assertThat(points.get(0).get("period_start").asText()).isEqualTo("2026-09-28");
    assertThat(points.get(0).get("period_end").asText()).isEqualTo("2026-10-04");
    assertThat(points.get(1).get("period_start").asText()).isEqualTo("2026-10-05");
    assertThat(points.get(1).get("period_end").asText()).isEqualTo("2026-10-11");
    assertThat(points.get(1).get("cost_usd").asText()).isEqualTo("3.0000");
  }

  @Test
  @DisplayName("Escenario 3: el periodo en curso viene marcado como parcial y los pasados no")
  void theCurrentPeriodIsPartialAndPastOnesAreNot() throws Exception {
    var today = LocalDate.now(ZoneOffset.UTC);
    var from = today.minusMonths(2).withDayOfMonth(1).toString();

    var body = body(mvc.perform(admin(series("month", from, today.toString()))).andExpect(status().isOk()));

    var points = body.get("points");
    assertThat(points).hasSize(3);
    assertThat(points.get(0).get("is_partial").asBoolean()).isFalse();
    assertThat(points.get(1).get("is_partial").asBoolean()).isFalse();
    assertThat(points.get(2).get("is_partial").asBoolean()).isTrue();
  }

  @Test
  @DisplayName("La respuesta tiene los mismos campos que los ejemplos del contrato")
  void responsesMatchTheShapeOfTheContractExamples() throws Exception {
    var week = body(mvc.perform(admin(series("week", "2026-10-01", "2026-10-10"))).andExpect(status().isOk()));
    var month =
        body(mvc.perform(admin(series("month", "2026-08-01", "2026-10-10").param("domain", "tutor")))
            .andExpect(status().isOk()));

    var weekExample = example("timeseries-week.json");
    var monthExample = example("timeseries-month-tutor.json");
    assertThat(keys(week)).isEqualTo(keys(weekExample));
    assertThat(keys(week.get("points").get(0))).isEqualTo(keys(weekExample.get("points").get(0)));
    assertThat(keys(week.get("period"))).isEqualTo(keys(weekExample.get("period")));
    assertThat(keys(month)).isEqualTo(keys(monthExample));
    assertThat(keys(month.get("points").get(0))).isEqualTo(keys(monthExample.get("points").get(0)));
  }

  @Test
  @DisplayName("CA5: granularidad invalida, ausente o rango de mas de 12 meses responden 422 con el parametro")
  void invalidQueriesAre422() throws Exception {
    var invalid = body(mvc.perform(admin(series("year", "2026-08-01", "2026-10-10"))).andExpect(status().isUnprocessableEntity())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)));
    var missing =
        body(mvc.perform(admin(get(SERIES).param("from", "2026-08-01").param("to", "2026-10-10")))
            .andExpect(status().isUnprocessableEntity()));
    var tooLong = body(mvc.perform(admin(series("month", "2025-01-01", "2026-10-10"))).andExpect(status().isUnprocessableEntity()));

    assertThat(invalid.get("type").asText()).isEqualTo("urn:tpi:llm:problem:invalid-parameter");
    assertThat(invalid.get("parameter").asText()).isEqualTo("granularity");
    assertThat(missing.get("parameter").asText()).isEqualTo("granularity");
    assertThat(tooLong.get("parameter").asText()).isEqualTo("to");
    assertThat(tooLong.get("detail").asText()).contains("12 meses");
  }

  @Test
  @DisplayName("Un dominio inexistente responde 404 y un rol distinto de ADMIN responde 403")
  void unknownDomainIs404AndNonAdminIs403() throws Exception {
    var notFound =
        body(mvc.perform(admin(series("month", "2026-08-01", "2026-10-10").param("domain", "crypto_mining")))
            .andExpect(status().isNotFound()));

    mvc.perform(asTeacher(series("month", "2026-08-01", "2026-10-10"), UUID.randomUUID()))
        .andExpect(status().isForbidden());
    assertThat(notFound.get("error").asText()).isEqualTo("not_found");
  }
}
