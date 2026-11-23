package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.application.worker.FunctionPolicyActivationWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Un cambio programado lleva el respaldo de la organización y su tope, que rigen junto con el modo en la fecha:
 * de punta a punta por HTTP, la base real y el worker que lo aplica.
 */
class FunctionPolicyScheduledFallbackIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/function-policies";

  private final UUID org = UUID.randomUUID();

  @Autowired private FunctionPolicyActivationWorker activationWorker;
  @Autowired private FunctionPolicyContext policyContext;

  @AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.course_function_policy where organization_id=?", org);
    jdbc.update("delete from llm.course_organizations where organization_id=?", org);
    jdbc.update("delete from llm.function_availability_policy where organization_id=?", org);
    jdbc.update("delete from llm.function_model_config where organization_id=?", org);
  }

  @Test
  void aScheduledFallbackWaitsForItsDateAndThenAppliesWithTheMode() throws Exception {
    givenOrganizationModel("authoring");
    String future = Instant.now().plus(7, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS).toString();
    putPolicy("authoring", body("ORGANIZATION", "fallback_to_organization", false)).andExpect(status().isOk());

    putPolicy("authoring", body("TEACHER_KEY_ONLY", "effective_at", future, "fallback_cap_usd", 5,
        "fallback_cap_period", "MONTH"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("ORGANIZATION"))
        .andExpect(jsonPath("$.fallback_to_organization").value(false))
        .andExpect(jsonPath("$.fallback_cap_usd").doesNotExist())
        .andExpect(jsonPath("$.pending_mode").value("TEACHER_KEY_ONLY"))
        .andExpect(jsonPath("$.pending_effective_at").value(future))
        .andExpect(jsonPath("$.pending_fallback_to_organization").value(true))
        .andExpect(jsonPath("$.pending_fallback_cap_usd").value(5.0))
        .andExpect(jsonPath("$.pending_fallback_cap_period").value("MONTH"));
    assertThat(jdbc.queryForObject("select fallback_to_org from llm.function_availability_policy_history"
        + " where organization_id=? and function='authoring' and action='SCHEDULED'", Boolean.class, org))
        .as("SCHEDULED anota el respaldo programado").isTrue();
    try (var ignored = organizationScope.bindOrganization(org)) {
      assertThat(policyContext.policy(org, null, ModelFunction.AUTHORING).inForceAt(Instant.now())
          .fallbackToOrganization()).as("hasta la fecha rige el de antes").isFalse();
    }

    makeDue("llm.function_availability_policy");
    try (var ignored = organizationScope.bindOrganization(org)) {
      var inForce = policyContext.policy(org, null, ModelFunction.AUTHORING).inForceAt(Instant.now());
      assertThat(inForce.fallbackToOrganization()).as("vencido rige aunque el worker no corrió").isTrue();
      assertThat(inForce.fallbackCapUsd()).isEqualByComparingTo("5");
    }
    activationWorker.applyDue();

    send(get(BASE)).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.function=='AUTHORING')].mode").value("TEACHER_KEY_ONLY"))
        .andExpect(jsonPath("$.items[?(@.function=='AUTHORING')].fallback_to_organization").value(true))
        .andExpect(jsonPath("$.items[?(@.function=='AUTHORING')].fallback_cap_usd").value(5.0))
        .andExpect(jsonPath("$.items[?(@.function=='AUTHORING')].fallback_cap_period").value("MONTH"));
    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy where organization_id=?"
        + " and function='authoring' and pending_mode is null and pending_fallback_to_org is null", Integer.class,
        org)).as("el pendiente se limpió entero").isEqualTo(1);
    assertThat(jdbc.queryForObject("select fallback_to_org from llm.function_availability_policy_history"
        + " where organization_id=? and function='authoring' and action='APPLIED'", Boolean.class, org))
        .as("APPLIED anota el respaldo aplicado").isTrue();
  }

  @Test
  void cancellingDiscardsTheScheduledFallbackAndKeepsTheOneInForce() throws Exception {
    putPolicy("tutor", body("TEACHER_KEY_ONLY", "fallback_to_organization", false)).andExpect(status().isOk())
        .andExpect(jsonPath("$.fallback_to_organization").value(true))
        .andExpect(jsonPath("$.pending_fallback_to_organization").value(false));

    send(delete(BASE + "/tutor/pending")).andExpect(status().isOk())
        .andExpect(jsonPath("$.fallback_to_organization").value(true))
        .andExpect(jsonPath("$.pending_fallback_to_organization").doesNotExist());

    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy where organization_id=?"
        + " and function='tutor' and pending_fallback_to_org is null and pending_fallback_cap_usd is null"
        + " and pending_fallback_cap_period is null", Integer.class, org)).isEqualTo(1);
  }

  @Test
  void aChangeScheduledBeforeTheMigrationKeepsTheFallbackInForceWhenApplied() throws Exception {
    jdbc.update("insert into llm.function_availability_policy(organization_id,function,mode,fallback_to_org,"
        + "pending_mode,pending_effective_at,pending_requested_by,pending_requested_at)"
        + " values (?,'tutor','ORGANIZATION',false,'OFF',now()-interval '1 second',?,now())", org,
        GatewayHeaders.ADMIN);

    activationWorker.applyDue();

    assertThat(jdbc.queryForMap("select mode,fallback_to_org from llm.function_availability_policy"
        + " where organization_id=? and function='tutor'", org))
        .containsEntry("mode", "OFF").containsEntry("fallback_to_org", false);
  }

  @Test
  void aCourseExceptionSchedulesItsFallbackToo() throws Exception {
    UUID course = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", course, org);
    send(put(BASE + "/tutor/courses/" + course).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(body("ORGANIZATION")))).andExpect(status().isOk());

    send(put(BASE + "/tutor/courses/" + course).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(body("TEACHER_KEY_ONLY", "fallback_to_organization", false))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("ORGANIZATION"))
        .andExpect(jsonPath("$.fallback_to_organization").value(true))
        .andExpect(jsonPath("$.pending_mode").value("TEACHER_KEY_ONLY"))
        .andExpect(jsonPath("$.pending_fallback_to_organization").value(false));

    makeDue("llm.course_function_policy");
    activationWorker.applyDue();

    send(get(BASE + "/tutor/courses/" + course)).andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("TEACHER_KEY_ONLY"))
        .andExpect(jsonPath("$.fallback_to_organization").value(false))
        .andExpect(jsonPath("$.pending_mode").doesNotExist());
  }

  @Test
  void anInvalidScheduledCapIsRejectedAndNothingChanges() throws Exception {
    putPolicy("tutor", body("TEACHER_KEY_ONLY", "fallback_to_organization", false, "fallback_cap_usd", 5,
        "fallback_cap_period", "MONTH"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_POLICY_INVALID"));

    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy where organization_id=?",
        Integer.class, org)).isZero();
  }

  private void givenOrganizationModel(String function) {
    jdbc.update("insert into llm.function_model_config(organization_id,function,model_deployment_id,enabled,"
        + "updated_at,updated_by_user_id) values (?,?,?,true,now(),?)", org, function, fakeDeployment("tutor"),
        GatewayHeaders.ADMIN);
  }

  private void makeDue(String table) {
    jdbc.update("update " + table + " set pending_effective_at=now()-interval '1 second'"
        + " where organization_id=? and pending_mode is not null", org);
  }

  private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(request)
        .header("X-Organization-Id", org).header("X-Request-Id", "scheduled-fallback-it");
  }

  private ResultActions send(MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(as(request));
  }

  private ResultActions putPolicy(String function, Map<String, Object> body) throws Exception {
    return send(put(BASE + "/" + function).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(body)));
  }

  private static Map<String, Object> body(String mode, Object... extra) {
    Map<String, Object> body = new HashMap<>();
    body.put("mode", mode);
    body.put("fallback_to_organization", true);
    body.put("reason", "respaldo programado");
    for (int i = 0; i < extra.length; i += 2) {
      body.put((String) extra[i], extra[i + 1]);
    }
    return body;
  }
}
