package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Informe de uso del respaldo por HTTP, con Postgres real. */
@DisplayName("GET /api/llm/function-policies/fallback-usage")
class FallbackUsageIT extends AbstractIntegrationIT {
  private static final String PATH = "/api/llm/function-policies/fallback-usage";
  private static final UUID OTHER_ORG = UUID.fromString("a0000000-0000-4000-8000-0000000000b2");
  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-0000000000f1");
  private static final UUID OTHER_COURSE = UUID.fromString("c0a80101-0000-4000-8000-0000000000f2");

  @BeforeEach
  void seed() {
    jdbc.update("delete from llm.course_fallback_spend");
    jdbc.update("delete from llm.ai_call_log where provider = 'acme'");
    ledger(TestOrganization.ID, COURSE, "generator", "2026-11", "1.50", "5.00", "2026-11-03T10:00:00Z");
    ledger(TestOrganization.ID, COURSE, "generator", "2026-10", "2.00", "5.00", "2026-10-20T10:00:00Z");
    ledger(TestOrganization.ID, COURSE, "tutor", "COURSE", "0.25", null, "2026-11-04T10:00:00Z");
    ledger(OTHER_ORG, OTHER_COURSE, "generator", "2026-11", "9.00", "20.00", "2026-11-03T10:00:00Z");
    call(TestOrganization.ID, COURSE, "GENERATOR", "ORG_FALLBACK", "2026-11-03T10:00:00Z");
    call(TestOrganization.ID, COURSE, "GENERATOR", "ORG_FALLBACK", "2026-11-05T10:00:00Z");
    call(TestOrganization.ID, COURSE, "GENERATOR", "ORG", "2026-11-05T11:00:00Z");
    call(TestOrganization.ID, COURSE, "GENERATOR", "ORG_FALLBACK", "2026-10-20T10:00:00Z");
    call(TestOrganization.ID, COURSE, "TUTOR", "ORG_FALLBACK", "2026-08-01T10:00:00Z");
    call(OTHER_ORG, OTHER_COURSE, "GENERATOR", "ORG_FALLBACK", "2026-11-03T10:00:00Z");
    call(OTHER_ORG, OTHER_COURSE, "GENERATOR", "ORG_FALLBACK", "2026-11-04T10:00:00Z");
    call(OTHER_ORG, OTHER_COURSE, "GENERATOR", "ORG_FALLBACK", "2026-11-05T10:00:00Z");
  }

  private void ledger(UUID org, UUID course, String function, String period, String spent, String cap,
      String updatedAt) {
    jdbc.update("insert into llm.course_fallback_spend (organization_id, course_cohort_id, function, period_key,"
        + " spent_usd, cap_usd, updated_at) values (?, ?, ?, ?, ?, ?, ?)", org, course, function, period,
        new BigDecimal(spent), cap == null ? null : new BigDecimal(cap), Timestamp.from(Instant.parse(updatedAt)));
  }

  private void call(UUID org, UUID course, String function, String routing, String at) {
    jdbc.update("insert into llm.ai_call_log (occurred_at, organization_id, function_key, provider, model, domain,"
        + " course_cohort_id, input_tokens, output_tokens, cost_usd, latency_ms, outcome, attempts, routing_reason)"
        + " values (?, ?, ?, 'acme', 'm1', 'tutor', ?, 1, 1, 0.1, 10, 'OK', 1, ?)",
        Timestamp.from(Instant.parse(at)), org, function, course, routing);
  }

  private JsonNode items(MockHttpServletRequestBuilder request) throws Exception {
    return body(mvc.perform(asHumanAdmin(request)).andExpect(status().isOk())).get("items");
  }

  private static JsonNode find(JsonNode items, String function, String period) {
    for (JsonNode item : items) {
      if (item.get("function").asText().equals(function) && item.get("period").asText().equals(period)) {
        return item;
      }
    }
    throw new AssertionError("sin renglón " + function + " " + period);
  }

  @Test
  @DisplayName("cuenta solo las llamadas ORG_FALLBACK del período y trae gasto y tope del ledger")
  void reportsCallsSpendAndCapPerPeriod() throws Exception {
    var items = items(get(PATH));

    assertThat(items).hasSize(3);
    var november = find(items, "GENERATOR", "2026-11");
    assertThat(november.get("course_id").asText()).isEqualTo(COURSE.toString());
    assertThat(november.get("calls_fallback").asInt()).isEqualTo(2);
    assertThat(november.get("spent_usd").decimalValue()).isEqualByComparingTo("1.5");
    assertThat(november.get("cap_usd").decimalValue()).isEqualByComparingTo("5");
    assertThat(find(items, "GENERATOR", "2026-10").get("calls_fallback").asInt()).isEqualTo(1);
    var tutor = find(items, "TUTOR", "COURSE");
    assertThat(tutor.get("calls_fallback").asInt()).isEqualTo(1);
    assertThat(tutor.has("cap_usd")).isFalse();
  }

  @Test
  @DisplayName("cada organización ve solo lo suyo")
  void eachOrganizationSeesOnlyItsOwn() throws Exception {
    var own = items(get(PATH));
    var other = body(mvc.perform(asHumanAdminOf(OTHER_ORG, get(PATH))).andExpect(status().isOk())).get("items");

    List<String> ownCourses = new ArrayList<>();
    own.forEach(item -> ownCourses.add(item.get("course_id").asText()));
    assertThat(ownCourses).containsOnly(COURSE.toString());
    assertThat(other).hasSize(1);
    assertThat(other.get(0).get("course_id").asText()).isEqualTo(OTHER_COURSE.toString());
    assertThat(other.get(0).get("calls_fallback").asInt()).isEqualTo(3);
    assertThat(other.get(0).get("spent_usd").decimalValue()).isEqualByComparingTo("9");
    assertThat(other.toString()).doesNotContain("user_id");
  }

  @Test
  @DisplayName("el filtro function acepta minúsculas y deja solo esa función")
  void filtersByFunction() throws Exception {
    var items = items(get(PATH).param("function", "tutor"));

    assertThat(items).hasSize(1);
    assertThat(items.get(0).get("function").asText()).isEqualTo("TUTOR");
  }

  @Test
  @DisplayName("from y to eligen los renglones con actividad en el rango, ambos inclusivos")
  void filtersByActivityRange() throws Exception {
    assertThat(items(get(PATH).param("from", "2026-11-01"))).hasSize(2);
    assertThat(items(get(PATH).param("to", "2026-10-31"))).hasSize(1);
    var narrow = items(get(PATH).param("from", "2026-11-04").param("to", "2026-11-04"));
    assertThat(narrow).hasSize(1);
    assertThat(narrow.get(0).get("function").asText()).isEqualTo("TUTOR");
  }

  @Test
  @DisplayName("una función desconocida, una fecha mal escrita o un rango al revés responden 422")
  void invalidParametersAreRejected() throws Exception {
    mvc.perform(asHumanAdmin(get(PATH).param("function", "nope"))).andExpect(status().isUnprocessableEntity());
    mvc.perform(asHumanAdmin(get(PATH).param("from", "ayer"))).andExpect(status().isUnprocessableEntity());
    mvc.perform(asHumanAdmin(get(PATH).param("from", "2026-11-05").param("to", "2026-11-01")))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  @DisplayName("quien no es ADMIN recibe 403")
  void aNonAdminIsForbidden() throws Exception {
    mvc.perform(humanTeacher(get(PATH))).andExpect(status().isForbidden());
  }
}
