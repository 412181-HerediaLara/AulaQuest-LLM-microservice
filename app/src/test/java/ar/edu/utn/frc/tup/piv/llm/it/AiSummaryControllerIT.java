package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Etapa 3 (3.5): resumen del mes frente al techo, con Postgres real. */
@DisplayName("GET /api/llm/admin/consumption/summary")
class AiSummaryControllerIT extends AbstractIntegrationIT {

  private static final String SUMMARY = "/api/llm/admin/consumption/summary";
  private static final Path EXAMPLES = Path.of("..", "docs", "contracts", "examples", "consumo-ia");
  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID COURSE_NO_AI = UUID.fromString("c0a80101-0000-4000-8000-000000000003");

  private final LocalDate today = LocalDate.now(ZoneOffset.UTC);

  @BeforeEach
  void seed() {
    jdbc.update("delete from llm.ai_call_log");
    Instant thisMonth = today.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(60);
    Instant lastMonth =
        YearMonth.from(today).minusMonths(1).atDay(15).atStartOfDay(ZoneOffset.UTC).toInstant();
    row("tutor", COURSE, true, thisMonth, "5.00000000");
    row("rag", COURSE_NO_AI, false, thisMonth, "4.00000000");
    row("tutor", COURSE, true, lastMonth, "9.00000000");
  }

  private void row(String domain, UUID course, boolean aiEnabled, Instant at, String cost) {
    jdbc.update(
        "insert into llm.ai_call_log (organization_id, occurred_at, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts) values (?, ?, 'TUTOR', 'acme', 'm1', ?, ?, ?, 100, 40, ?, 1, 'OK', 1)",
        TestOrganization.ID,
        Timestamp.from(at),
        domain,
        course,
        aiEnabled,
        new BigDecimal(cost));
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", "llm.golden-set.manage llm.consumption.read")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN");
  }

  private static List<String> keys(JsonNode node) {
    var names = new ArrayList<String>();
    node.fieldNames().forEachRemaining(names::add);
    return names.stream().sorted().toList();
  }

  private String usd(BigDecimal value) {
    return value.setScale(4, RoundingMode.HALF_UP).toPlainString();
  }

  @Test
  @DisplayName("Escenario 2: el mes en curso trae costo, techo, porcentaje y proyeccion de cierre")
  void theCurrentMonthComesWithCeilingPercentageAndProjection() throws Exception {
    var body = body(mvc.perform(admin(get(SUMMARY))).andExpect(status().isOk()));

    var expectedProjection =
        new BigDecimal("5")
            .multiply(BigDecimal.valueOf(YearMonth.from(today).lengthOfMonth()))
            .divide(BigDecimal.valueOf(today.getDayOfMonth()), 8, RoundingMode.HALF_UP);
    var month = body.get("month");
    assertThat(body.get("estimated").asBoolean()).isTrue();
    assertThat(body.get("include_non_ai").asBoolean()).isFalse();
    assertThat(body.get("period").get("to").asText()).isEqualTo(today.toString());
    assertThat(month.get("month").asText()).isEqualTo(YearMonth.from(today).toString());
    assertThat(month.get("cost_usd").asText()).isEqualTo("5.0000");
    assertThat(month.get("calls").asInt()).isEqualTo(1);
    assertThat(month.get("tokens_in").asInt()).isEqualTo(100);
    assertThat(month.get("tokens_out").asInt()).isEqualTo(40);
    assertThat(month.get("ceiling_usd").asText()).isEqualTo("20.0000");
    assertThat(month.get("ceiling_used_pct").asText()).isEqualTo("25.00");
    assertThat(month.get("projected_close_usd").asText()).isEqualTo(usd(expectedProjection));
    assertThat(month.get("is_partial").asBoolean()).isTrue();
  }

  @Test
  @DisplayName("Con include_non_ai=true suma el curso sin IA y el porcentaje lo refleja")
  void includingCoursesWithoutAiRaisesTheMonthCost() throws Exception {
    var body =
        body(mvc.perform(admin(get(SUMMARY).param("include_non_ai", "true"))).andExpect(status().isOk()));

    assertThat(body.get("include_non_ai").asBoolean()).isTrue();
    assertThat(body.get("month").get("cost_usd").asText()).isEqualTo("9.0000");
    assertThat(body.get("month").get("ceiling_used_pct").asText()).isEqualTo("45.00");
  }

  @Test
  @DisplayName("Un mes ya terminado se proyecta a su propio costo y no es parcial")
  void aFinishedMonthIsNotPartial() throws Exception {
    var lastDay = YearMonth.from(today).minusMonths(1).atEndOfMonth();

    var body = body(mvc.perform(admin(get(SUMMARY).param("to", lastDay.toString()))).andExpect(status().isOk()));

    var month = body.get("month");
    assertThat(month.get("month").asText()).isEqualTo(YearMonth.from(today).minusMonths(1).toString());
    assertThat(month.get("cost_usd").asText()).isEqualTo("9.0000");
    assertThat(month.get("projected_close_usd").asText()).isEqualTo("9.0000");
    assertThat(month.get("is_partial").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("La respuesta tiene los mismos campos que el ejemplo del contrato, saldo incluido")
  void theShapeMatchesTheContractExample() throws Exception {
    var body = body(mvc.perform(admin(get(SUMMARY))).andExpect(status().isOk()));

    var example = json.readTree(Files.readString(EXAMPLES.resolve("summary.json")));
    assertThat(keys(body)).isEqualTo(keys(example));
    assertThat(keys(body.get("balance"))).isEqualTo(keys(example.get("balance")));
    assertThat(keys(body.get("month"))).isEqualTo(keys(example.get("month")));
    assertThat(keys(body.get("period"))).isEqualTo(keys(example.get("period")));
  }

  @Test
  @DisplayName("Un rol distinto de ADMIN recibe 403 y un valor invalido recibe 422")
  void nonAdminIsForbiddenAndInvalidValuesAreRejected() throws Exception {
    mvc.perform(asTeacher(get(SUMMARY), UUID.randomUUID()))
        .andExpect(status().isForbidden())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    var invalid =
        body(mvc.perform(admin(get(SUMMARY).param("include_non_ai", "si"))).andExpect(status().isUnprocessableEntity()));

    assertThat(invalid.get("parameter").asText()).isEqualTo("include_non_ai");
  }
}
