package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.inference.JdbcInferenceBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

/** The budget of practical grading of one course: the admin endpoint and the cap the reservation reads. */
@Transactional
class CoursePracticalGraderBudgetIT extends AbstractIntegrationIT {
  private static final String SERVICE = "practical-challenge-service";

  @Autowired
  private PlatformTransactionManager transactions;

  private static String route(UUID course) {
    return "/api/llm/admin/courses/" + course + "/practical-grader-budget";
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(asHumanAdmin(request)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsString());
  }

  private JdbcInferenceBudget budget(String capUsd) {
    return new JdbcInferenceBudget(jdbc, transactions, new BigDecimal(capUsd), Duration.ofDays(30));
  }

  @Test
  void theDefaultRulesUntilTheAdminSavesAnOverrideAndDroppingItRestoresTheDefault() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);

    JsonNode initial = call(get(route(course)), 200);
    assertThat(initial.get("overridden").asBoolean()).isFalse();
    assertThat(initial.get("cap_usd").decimalValue()).isEqualByComparingTo(initial.get("default_cap_usd")
        .decimalValue());

    JsonNode saved = call(put(route(course)).content("{\"cap_usd\":80.5,\"window_days\":7}"), 200);
    assertThat(saved.get("overridden").asBoolean()).isTrue();
    assertThat(saved.get("cap_usd").decimalValue()).isEqualByComparingTo("80.5");
    assertThat(saved.get("window_days").asInt()).isEqualTo(7);

    JsonNode reset = call(delete(route(course)), 200);
    assertThat(reset.get("overridden").asBoolean()).isFalse();
    assertThat(jdbc.queryForObject("select count(*) from llm.course_practical_grader_budget where"
        + " course_cohort_id = ?", Integer.class, course)).isZero();
  }

  @Test
  void anInvalidCapOrWindowIsRejectedWithoutStoringAnything() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);

    for (String body : new String[] {"{\"cap_usd\":-1,\"window_days\":7}", "{\"cap_usd\":5,\"window_days\":0}",
        "{\"window_days\":7}", "{\"cap_usd\":5}"}) {
      assertThat(call(put(route(course)).content(body), 422).get("code").asText()).isEqualTo("VALIDATION_ERROR");
    }
    assertThat(jdbc.queryForObject("select count(*) from llm.course_practical_grader_budget where"
        + " course_cohort_id = ?", Integer.class, course)).isZero();
  }

  @Test
  void aCourseOverrideReplacesTheDefaultCap() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    var heavy = new InferenceKey(SERVICE, course, UUID.randomUUID());
    var budget = budget("5");

    assertThat(budget.reserve(heavy, new BigDecimal("20"))).isFalse();

    call(put(route(course)).content("{\"cap_usd\":30,\"window_days\":30}"), 200);

    assertThat(budget.reserve(heavy, new BigDecimal("20"))).isTrue();
    assertThat(budget.reserve(new InferenceKey(SERVICE, course, UUID.randomUUID()), new BigDecimal("11")))
        .isFalse();

    UUID untouched = UUID.randomUUID();
    assertThat(budget.reserve(new InferenceKey(SERVICE, untouched, UUID.randomUUID()), new BigDecimal("20")))
        .isFalse();
  }

  @Test
  void theOverrideOfAnotherOrganizationCourseAnswers404AndOnlyAnAdminChangesIt() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);

    var foreign = mvc.perform(asHumanAdminOf(UUID.randomUUID(),
        put(route(course)).content("{\"cap_usd\":1,\"window_days\":1}"))).andReturn().getResponse();
    assertThat(foreign.getStatus()).as(foreign.getContentAsString()).isEqualTo(404);

    var teacher = GatewayHeaders.humanAs(GatewayHeaders.PROFESSOR, "PROFESSOR");
    for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {get(route(course)),
        put(route(course)).content("{\"cap_usd\":1,\"window_days\":1}"), delete(route(course))}) {
      var response = mvc.perform(teacher.apply(request).header("X-Organization-Id", TestOrganization.ID.toString())
          .contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
      assertThat(response.getStatus()).isEqualTo(403);
    }
    assertThat(jdbc.queryForObject("select count(*) from llm.course_practical_grader_budget where"
        + " course_cohort_id = ?", Integer.class, course)).isZero();
  }

  @Test
  void anOverrideOfAnotherOrganizationIsIgnored() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    jdbc.update("insert into llm.course_practical_grader_budget (course_cohort_id, organization_id, cap_usd,"
        + " window_days, updated_at) values (?, ?, 1000, 30, now())", course, UUID.randomUUID());

    assertThat(budget("5").reserve(new InferenceKey(SERVICE, course, UUID.randomUUID()), new BigDecimal("20")))
        .isFalse();

    jdbc.update("insert into llm.course_practical_grader_budget (course_cohort_id, organization_id, cap_usd,"
        + " window_days, updated_at) values (?, ?, 1000, 30, now())", course, TestOrganization.ID);

    assertThat(budget("5").reserve(new InferenceKey(SERVICE, course, UUID.randomUUID()), new BigDecimal("20")))
        .isTrue();
  }

  @Test
  void aRecordedFallbackCountsAgainstTheCourseCapEvenWhenItGoesOverIt() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    var fallback = new InferenceKey(SERVICE, course, UUID.randomUUID());
    var budget = budget("5");

    budget.record(fallback, new BigDecimal("4"));
    budget.record(fallback, new BigDecimal("4"));
    assertThat(jdbc.queryForObject("select count(*) from llm.inference_budget_reservations where"
        + " course_cohort_id = ? and state = 'SETTLED'", Integer.class, course)).isEqualTo(1);
    assertThat(budget.reserve(new InferenceKey(SERVICE, course, UUID.randomUUID()), new BigDecimal("2"))).isFalse();

    budget.record(new InferenceKey(SERVICE, course, UUID.randomUUID()), new BigDecimal("9"));
    assertThat(jdbc.queryForObject("select sum(settled_usd) from llm.inference_budget_reservations where"
        + " course_cohort_id = ?", BigDecimal.class, course)).isEqualByComparingTo("13");
  }
}
