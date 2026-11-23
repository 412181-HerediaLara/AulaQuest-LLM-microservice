package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.worker.FunctionPolicyActivationWorker;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** API admin de la política por función contra la base real: modos, pendiente, impacto, historial y aislamiento. */
class FunctionPolicyAdminIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/function-policies";

  private final UUID orgA = UUID.randomUUID();
  private final UUID orgB = UUID.randomUUID();

  @Autowired private FunctionPolicyActivationWorker activationWorker;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort functionPolicies;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext policyContext;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyImpactPort policyImpacts;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.TeacherNoticeRecipients recipients;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort policyNotices;

  @Test
  void policyImpactAndNoticesFollowGovernedActivationFunctions() {
    UUID course = UUID.randomUUID();
    UUID agentOwner = UUID.randomUUID();
    UUID evaluatorOwner = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", course, orgA);
    jdbc.update("insert into llm.personal_key_course_activation(owner_user_id,course_cohort_id,function,"
        + "model_deployment_id,enabled,organization_id) values (?,?,?,?,true,?),(?,?,?,?,true,?)",
        agentOwner, course, "agent", fakeDeployment("tutor"), orgA,
        evaluatorOwner, course, "evaluator", fakeDeployment("evaluator"), orgA);
    try (var ignored = organizationScope.bindOrganization(orgA)) {
      var tutor = ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR;
      var agent = ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.AGENT;
      var grader = ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.OPEN_ANSWER_GRADER;
      assertThat(policyImpacts.activeKeys(orgA, agent)).isEqualTo(1);
      assertThat(policyImpacts.activeKeys(orgA, tutor)).as("la política del tutor ya no gobierna al agente").isZero();
      assertThat(recipients.ownersOfPolicy(orgA, course, tutor)).isEmpty();
      assertThat(policyImpacts.activeKeys(orgA, grader)).isEqualTo(1);
      assertThat(recipients.ownersOfPolicy(orgA, course, agent)).containsExactly(agentOwner);
      assertThat(recipients.ownersOfPolicy(orgA, course, grader)).containsExactly(evaluatorOwner);
      policyNotices.courseModeChanged(new ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort
          .CourseModeChange(orgA, course, agent,
              ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode.OFF, 1, null));
      assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where organization_id=?"
          + " and message_key=? and event_type='AI_FUNCTION_MODE_CHANGED'", Integer.class,
          orgA, agentOwner.toString())).isEqualTo(1);
      jdbc.update("insert into llm.course_function_policy(organization_id,course_cohort_id,function,mode)"
          + " values (?,?,'agent','OFF'),(?,?,'open_answer_grader','OFF')", orgA, course, orgA, course);
      assertThat(policyImpacts.activeKeys(orgA, agent)).isZero();
      assertThat(policyImpacts.activeKeys(orgA, grader)).isZero();
      assertThat(recipients.ofFunction(orgA, "agent", false)).isEmpty();
      assertThat(recipients.ofFunction(orgA, "open_answer_grader", false)).isEmpty();
    }
  }

  @Test
  void scheduledNewAndInactiveExceptionsRemainInvisibleToResolutionUntilActivation() throws Exception {
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?),(?,?)",
        first, orgA, second, orgA);
    putPolicy(orgA, "tutor", policyBody("OFF", "effective_at", Instant.now().minusSeconds(60).toString()))
        .andExpect(status().isOk());
    send(orgA, put(BASE + "/tutor/courses/" + second).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(policyBody("ORGANIZATION")))).andExpect(status().isOk());
    send(orgA, delete(BASE + "/tutor/courses/" + second).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("reason", "remove", "version", 1,
            "effective_at", Instant.now().minusSeconds(60).toString()))))
        .andExpect(status().isOk());
    Map<String, Object> body = policyBody("OFF");
    body.put("course_ids", java.util.List.of(first, second));
    body.put("versions", Map.of(second.toString(), 2));
    send(orgA, put(BASE + "/tutor/courses").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(body))).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].active").value(false))
        .andExpect(jsonPath("$.items[1].active").value(false));
    send(orgA, get(BASE + "/tutor/courses")).andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(2));
    send(orgA, get(BASE + "/tutor/courses/" + first)).andExpect(status().isOk())
        .andExpect(jsonPath("$.pending_mode").value("OFF"));
    try (var ignored = organizationScope.bindOrganization(orgA)) {
      assertThat(functionPolicies.findCourse(orgA, first, ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR))
          .isEmpty();
      assertThat(functionPolicies.findCourse(orgA, second, ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR))
          .isEmpty();
      assertThat(policyContext.policy(orgA, first, ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR).mode())
          .isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode.OFF);
    }
    putPolicy(orgA, "tutor", policyBody("ORGANIZATION")).andExpect(status().isOk());
    try (var ignored = organizationScope.bindOrganization(orgA)) {
      assertThat(policyContext.policy(orgA, first, ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR).mode())
          .isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode.ORGANIZATION);
    }
    jdbc.update("update llm.course_function_policy set pending_effective_at=now()-interval '1 second'"
        + " where organization_id=? and course_cohort_id in (?,?)", orgA, first, second);
    activationWorker.applyDue();
    try (var ignored = organizationScope.bindOrganization(orgA)) {
      assertThat(functionPolicies.findCourse(orgA, first, ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR))
          .isPresent();
      assertThat(functionPolicies.findCourse(orgA, second, ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR))
          .isPresent();
    }
  }

  @org.junit.jupiter.api.AfterEach
  void cleanUp() {
    jdbc.update("delete from llm.course_function_policy where organization_id in (?, ?)", orgA, orgB);
    jdbc.update("delete from llm.course_organizations where organization_id in (?, ?)", orgA, orgB);
    jdbc.update("delete from llm.function_availability_policy where organization_id in (?, ?)", orgA, orgB);
    jdbc.update("delete from llm.function_model_config where organization_id in (?, ?)", orgA, orgB);
  }

  @Test
  void courseExceptionCanBeCreatedRemovedAndReactivatedAndIsScopedToItsOrganization() throws Exception {
    UUID course = UUID.randomUUID();
    UUID foreignCourse = UUID.randomUUID();
    UUID courseTeacher = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?),(?,?)",
        course, orgA, foreignCourse, orgB);
    jdbc.update("insert into llm.personal_key_course_activation(owner_user_id,course_cohort_id,function,"
        + "model_deployment_id,enabled) values (?,?,?,?,true)", courseTeacher, course, "tutor",
        fakeDeployment("tutor"));
    jdbc.update("insert into llm.course_function_policy(organization_id,course_cohort_id,function,mode)"
        + " values (?,?,'tutor','ORGANIZATION')", orgA, course);

    send(orgA, put(BASE + "/code_agent/courses/" + course).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(policyBody("TEACHER_KEY_ONLY", "fallback_to_organization", false))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pending_mode").value("TEACHER_KEY_ONLY"));
    send(orgA, put(BASE + "/generator/courses/" + course).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(policyBody("TEACHER_KEY_ONLY", "fallback_to_organization", true))))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL"));
    send(orgA, put(BASE + "/moderator/courses/" + course).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(policyBody("OFF"))))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED"));
    send(orgA, put(BASE + "/moderator/courses/" + course).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(policyBody("OFF", "acknowledge_dependents", true))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pending_mode").value("OFF"));

    send(orgA, put(BASE + "/tutor/courses/" + course).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(policyBody("OFF"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.course_id").value(course.toString()))
        .andExpect(jsonPath("$.mode").value("ORGANIZATION"))
        .andExpect(jsonPath("$.pending_mode").value("OFF"))
        .andExpect(jsonPath("$.active").value(true))
        .andExpect(jsonPath("$.version").value(2));
    assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where event_type=? and message_key=?"
        + " and organization_id=?", Integer.class, "AI_FUNCTION_MODE_CHANGE_SCHEDULED", courseTeacher.toString(), orgA))
        .as("el cambio de excepción avisa al dueño del curso").isEqualTo(1);

    putPolicy(orgA, "tutor", policyBody("OFF")).andExpect(status().isOk());
    assertThat(jdbc.queryForObject("select count(*) from llm.event_outbox where event_type=? and message_key=?"
        + " and organization_id=?", Integer.class, "AI_FUNCTION_MODE_CHANGE_SCHEDULED", courseTeacher.toString(), orgA))
        .as("el cambio de organización omite el curso con excepción activa").isEqualTo(1);

    send(orgA, get(BASE + "/tutor/courses")).andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].course_id").value(course.toString()));
    send(orgA, get(BASE)).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[0].function").value("TUTOR"))
        .andExpect(jsonPath("$.items[0].course_exceptions").value(1));
    send(orgA, get(BASE + "/tutor/courses/" + course)).andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("ORGANIZATION"))
        .andExpect(jsonPath("$.pending_mode").value("OFF"));
    send(orgA, get(BASE + "/tutor/courses/" + foreignCourse)).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("LLM_COURSE_COHORT_NOT_FOUND"));
    send(orgA, put(BASE + "/tutor/courses/" + foreignCourse).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(policyBody("ORGANIZATION")))).andExpect(status().isNotFound());
    send(orgA, delete(BASE + "/tutor/courses/" + foreignCourse).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("reason", "retiro", "version", 1))))
        .andExpect(status().isNotFound());
    send(orgA, get(BASE + "/tutor/courses/" + foreignCourse + "/impact").param("mode", "OFF"))
        .andExpect(status().isNotFound());
    send(orgA, get(BASE + "/tutor/courses/" + foreignCourse + "/history"))
        .andExpect(status().isNotFound());
    send(orgA, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
        BASE + "/tutor/courses/removals").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("course_ids", java.util.List.of(foreignCourse), "reason", "retiro",
            "versions", Map.of(foreignCourse.toString(), 1))))).andExpect(status().isNotFound());
    send(orgA, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
        BASE + "/tutor/courses/impact").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("course_ids", java.util.List.of(foreignCourse), "mode", "OFF"))))
        .andExpect(status().isNotFound());

    send(orgA, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
        BASE + "/tutor/courses/" + course).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("reason", "restaurar default", "version", 2))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.active").value(false))
        .andExpect(jsonPath("$.mode").value("ORGANIZATION"))
        .andExpect(jsonPath("$.pending_removal").value(false))
        .andExpect(jsonPath("$.version").value(3));
    assertThat(jdbc.queryForObject("select count(*) from llm.course_function_policy"
        + " where organization_id=? and course_cohort_id=? and function='tutor'", Integer.class, orgA, course))
        .as("la baja es lógica").isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy_history"
        + " where organization_id=? and course_cohort_id=? and action='REMOVED'", Integer.class, orgA, course))
        .isEqualTo(1);

    send(orgA, put(BASE + "/tutor/courses/" + course).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(policyBody("OFF"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.active").value(false))
        .andExpect(jsonPath("$.version").value(4));
    send(orgA, put(BASE + "/tutor/courses/" + course).header("If-Match", 1)
        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(policyBody("OFF"))))
        .andExpect(status().isConflict());
    send(orgA, get(BASE + "/tutor/courses/" + course + "/history")).andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(3))
        .andExpect(jsonPath("$.items[0].course_cohort_id").value(course.toString()))
        .andExpect(jsonPath("$.items[0].action").value("SCHEDULED"))
        .andExpect(jsonPath("$.items[1].action").value("REMOVED"))
        .andExpect(jsonPath("$.items[2].action").value("SCHEDULED"));
  }

  @Test
  void bulkCourseExceptionsAreAtomicAndImpactMatchesTheSingles() throws Exception {
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    UUID third = UUID.randomUUID();
    UUID foreign = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?),(?,?),(?,?),(?,?)",
        first, orgA, second, orgA, third, orgA, foreign, orgB);
    Map<String, Object> body = policyBody("ORGANIZATION");
    body.put("course_ids", java.util.List.of(first, second, third));
    send(orgA, put(BASE + "/tutor/courses").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(body))).andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(3));
    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy_history"
        + " where organization_id=? and function='tutor' and course_cohort_id in (?,?,?)",
        Integer.class, orgA, first, second, third)).isEqualTo(3);

    Map<String, Object> impactBody = Map.of("course_ids", java.util.List.of(first, second, third), "mode", "OFF");
    send(orgA, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
        BASE + "/tutor/courses/impact").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(impactBody))).andExpect(status().isOk())
        .andExpect(jsonPath("$.total.courses_affected").value(3))
        .andExpect(jsonPath("$.per_course.length()").value(3));
    for (var invalid : java.util.List.of(
        Map.of("course_ids", java.util.List.of(first)),
        Map.of("course_ids", java.util.List.of(first), "mode", ""))) {
      send(orgA, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
          BASE + "/tutor/courses/impact").contentType(MediaType.APPLICATION_JSON)
          .content(json.writeValueAsString(invalid))).andExpect(status().isBadRequest())
          .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
              .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    Map<String, Object> foreignBody = policyBody("OFF");
    foreignBody.put("course_ids", java.util.List.of(first, foreign));
    send(orgA, put(BASE + "/tutor/courses").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(foreignBody))).andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("LLM_COURSE_COHORT_NOT_FOUND"));
    assertThat(jdbc.queryForObject("select count(*) from llm.course_function_policy"
        + " where organization_id=? and function='tutor' and course_cohort_id in (?,?)",
        Integer.class, orgA, first, second)).isEqualTo(2);

    Map<String, Object> staleBody = policyBody("OFF");
    staleBody.put("course_ids", java.util.List.of(first, second));
    staleBody.put("versions", Map.of(first.toString(), 0, second.toString(), 1));
    send(orgA, put(BASE + "/tutor/courses").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(staleBody))).andExpect(status().isConflict());
    staleBody.remove("versions");
    send(orgA, put(BASE + "/tutor/courses").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(staleBody))).andExpect(status().isConflict());
    send(orgA, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
        BASE + "/tutor/courses/removals").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(Map.of("course_ids", java.util.List.of(first, second),
            "reason", "retiro", "versions", Map.of(first.toString(), 1)))))
        .andExpect(status().isBadRequest());
    assertThat(jdbc.queryForObject("select count(*) from llm.course_function_policy"
        + " where organization_id=? and function='tutor' and course_cohort_id in (?,?) and version=1",
        Integer.class, orgA, first, second)).isEqualTo(2);

    Map<String, Object> duplicateBody = policyBody("OFF");
    duplicateBody.put("course_ids", java.util.List.of(first, first));
    send(orgA, put(BASE + "/tutor/courses").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(duplicateBody))).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_POLICY_INVALID"));

    Map<String, Object> fallbackBody = policyBody("TEACHER_KEY_ONLY", "fallback_to_organization", true);
    fallbackBody.put("course_ids", java.util.List.of(first, second));
    send(orgA, put(BASE + "/generator/courses").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(fallbackBody))).andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL"))
        .andExpect(jsonPath("$.params.course_id").value(first.toString()));

    Map<String, Object> moderatorBody = policyBody("OFF");
    moderatorBody.put("course_ids", java.util.List.of(first, second));
    send(orgA, put(BASE + "/moderator/courses").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(moderatorBody))).andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED"))
        .andExpect(jsonPath("$.params.course_id").value(first.toString()));
    moderatorBody.put("acknowledge_dependents", true);
    send(orgA, put(BASE + "/moderator/courses").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(moderatorBody))).andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(2));

    Map<String, Object> emptyBody = policyBody("OFF");
    emptyBody.put("course_ids", java.util.List.of());
    send(orgA, put(BASE + "/tutor/courses").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(emptyBody))).andExpect(status().isBadRequest());
    Map<String, Object> oversizedBody = policyBody("OFF");
    oversizedBody.put("course_ids", java.util.stream.IntStream.range(0, 201)
        .mapToObj(ignored -> UUID.randomUUID()).toList());
    send(orgA, put(BASE + "/tutor/courses").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(oversizedBody))).andExpect(status().isBadRequest());

    Map<String, Object> removalBody = new HashMap<>();
    putPolicy(orgA, "tutor", policyBody("OFF", "effective_at",
        Instant.now().minus(1, ChronoUnit.DAYS).toString())).andExpect(status().isOk());
    removalBody.put("course_ids", java.util.List.of(first, second, third));
    removalBody.put("reason", "retiro masivo");
    removalBody.put("effective_at", Instant.now().plus(1, ChronoUnit.DAYS).toString());
    removalBody.put("versions", Map.of(first.toString(), 1, second.toString(), 1, third.toString(), 1));
    send(orgA, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
        BASE + "/tutor/courses/removals").contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(removalBody))).andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(3))
        .andExpect(jsonPath("$.items[0].pending_removal").value(true));
    jdbc.update("update llm.course_function_policy set pending_effective_at=now()-interval '1 second'"
        + " where organization_id=? and function='tutor' and course_cohort_id in (?,?,?)",
        orgA, first, second, third);
    activationWorker.applyDue();
    assertThat(jdbc.queryForObject("select count(*) from llm.course_function_policy"
        + " where organization_id=? and function='tutor' and course_cohort_id in (?,?,?) and not active",
        Integer.class, orgA, first, second, third)).isEqualTo(3);
    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy_history"
        + " where organization_id=? and function='tutor' and action='REMOVED' and course_cohort_id in (?,?,?)",
        Integer.class, orgA, first, second, third)).isEqualTo(3);
  }

  private MockHttpServletRequestBuilder as(UUID org, String role, MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(GatewayHeaders.ADMIN, role).apply(request)
        .header("X-Organization-Id", org).header("X-Request-Id", "function-policy-it");
  }

  private ResultActions send(UUID org, MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(as(org, "ADMIN", request));
  }

  private ResultActions putPolicy(UUID org, String function, Map<String, Object> body) throws Exception {
    return send(org, put(BASE + "/" + function).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(body)));
  }

  private static Map<String, Object> policyBody(String mode, Object... extra) {
    Map<String, Object> body = new HashMap<>();
    body.put("mode", mode);
    body.put("fallback_to_organization", true);
    body.put("reason", "prueba del IT");
    for (int i = 0; i < extra.length; i += 2) {
      body.put((String) extra[i], extra[i + 1]);
    }
    return body;
  }

  private int historyCount(UUID org, String function, String action) {
    return jdbc.queryForObject("select count(*) from llm.function_availability_policy_history"
        + " where organization_id=? and function=? and action=?", Integer.class, org, function, action);
  }

  @Test
  void listGivesEveryFunctionWithTheDefaultWhereThereIsNoRowAndNeverSocialModeration() throws Exception {
    // 13: todas las funciones salvo las tres de moderación social, incluidas el segundo evaluador y el árbitro.
    send(orgA, get(BASE)).andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(13))
        .andExpect(jsonPath("$.items[?(@.function=='TUTOR')].mode").value("ORGANIZATION"))
        .andExpect(jsonPath("$.items[?(@.function=='TUTOR')].is_default").value(true))
        .andExpect(jsonPath("$.items[?(@.function=='TUTOR')].version").value(0))
        .andExpect(jsonPath("$.items[?(@.function=='TUTOR')].ai_hold_hours").value(72))
        .andExpect(jsonPath("$.items[?(@.function=='GENERATOR')].fallback_to_organization").value(false))
        .andExpect(jsonPath("$.items[?(@.function=='AGENT')].mode").value("ORGANIZATION"))
        .andExpect(jsonPath("$.items[?(@.function=='SOCIAL_MODERATION')]").isEmpty());

    putPolicy(orgA, "tutor", policyBody("ORGANIZATION", "ai_hold_hours", 48)).andExpect(status().isOk());

    send(orgA, get(BASE)).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.function=='TUTOR')].is_default").value(false))
        .andExpect(jsonPath("$.items[?(@.function=='TUTOR')].ai_hold_hours").value(48))
        .andExpect(jsonPath("$.items[?(@.function=='EVALUATOR')].is_default").value(true));
  }

  @Test
  void organizationModeAppliesNowAndAcceptsLowercaseInThePath() throws Exception {
    putPolicy(orgA, "evaluator", policyBody("ORGANIZATION")).andExpect(status().isOk())
        .andExpect(jsonPath("$.function").value("EVALUATOR"))
        .andExpect(jsonPath("$.mode").value("ORGANIZATION"))
        .andExpect(jsonPath("$.pending_mode").doesNotExist())
        .andExpect(jsonPath("$.is_default").value(false))
        .andExpect(jsonPath("$.version").value(1))
        .andExpect(jsonPath("$.updated_by").value(GatewayHeaders.ADMIN.toString()));

    assertThat(historyCount(orgA, "evaluator", "CHANGED")).isEqualTo(1);
  }

  @Test
  void offWithoutDateIsPendingInSevenDaysAndScheduled() throws Exception {
    Instant before = Instant.now();

    putPolicy(orgA, "tutor", policyBody("OFF")).andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("ORGANIZATION"))
        .andExpect(jsonPath("$.pending_mode").value("OFF"))
        .andExpect(jsonPath("$.pending_requested_by").value(GatewayHeaders.ADMIN.toString()));

    Instant effective = jdbc.queryForObject("select pending_effective_at from llm.function_availability_policy"
        + " where organization_id=? and function='tutor'", java.sql.Timestamp.class, orgA).toInstant();
    assertThat(effective).as("+7 días").isBetween(before.plus(7, ChronoUnit.DAYS).minusSeconds(5),
        Instant.now().plus(7, ChronoUnit.DAYS).plusSeconds(5));
    assertThat(historyCount(orgA, "tutor", "SCHEDULED")).isEqualTo(1);
    assertThat(historyCount(orgA, "tutor", "CHANGED")).isZero();
  }

  @Test
  void aPastDateAppliesNowAndAFutureOneIsKept() throws Exception {
    putPolicy(orgA, "generator", policyBody("OFF", "effective_at", Instant.now().minus(1, ChronoUnit.DAYS).toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("OFF"))
        .andExpect(jsonPath("$.pending_mode").doesNotExist());
    assertThat(historyCount(orgA, "generator", "CHANGED")).isEqualTo(1);

    Instant future = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
    jdbc.update("insert into llm.function_model_config(organization_id,function,model_deployment_id,enabled,"
        + "updated_at,updated_by_user_id) values (?,?,?,true,now(),?)", orgA, "authoring",
        fakeDeployment("tutor"), GatewayHeaders.ADMIN);
    putPolicy(orgA, "authoring", policyBody("TEACHER_KEY_ONLY", "effective_at", future.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("ORGANIZATION"))
        .andExpect(jsonPath("$.pending_mode").value("TEACHER_KEY_ONLY"))
        .andExpect(jsonPath("$.pending_effective_at").value(future.toString()));
  }

  @Test
  void theModeratorToOffNeedsTheDependentsAcknowledged() throws Exception {
    putPolicy(orgA, "moderator", policyBody("OFF")).andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED"));
    putPolicy(orgA, "moderator", policyBody("TEACHER_KEY_ONLY", "acknowledge_dependents", false))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED"));
    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy"
        + " where organization_id=?", Integer.class, orgA)).as("no se guardó nada").isZero();

    putPolicy(orgA, "moderator", policyBody("OFF", "acknowledge_dependents", true)).andExpect(status().isOk())
        .andExpect(jsonPath("$.pending_mode").value("OFF"));
  }

  @Test
  void invalidPoliciesAnswer422WithTheirCode() throws Exception {
    for (Object[] invalid : new Object[][] {
        {"agent", policyBody(null)},
        {"social_moderation", policyBody("OFF")},
        {"tutor", policyBody("APAGADA")},
        {"tutor", policyBody(null)},
        {"tutor", policyBody("ORGANIZATION", "fallback_cap_usd", 10)},
        {"tutor", policyBody("ORGANIZATION", "fallback_cap_period", "WEEK")},
        {"tutor", policyBody("ORGANIZATION", "fallback_to_organization", false, "fallback_cap_usd", 10,
            "fallback_cap_period", "WEEK")},
        {"tutor", policyBody("ORGANIZATION", "fallback_cap_usd", 10, "fallback_cap_period", "AÑO")},
        {"tutor", policyBody("ORGANIZATION", "ai_hold_hours", 0)},
        {"tutor", policyBody("ORGANIZATION", "reason", " ")},
        {"tutor", policyBody("ORGANIZATION", "fallback_to_organization", null)}}) {
      @SuppressWarnings("unchecked")
      Map<String, Object> payload = (Map<String, Object>) invalid[1];
      putPolicy(orgA, (String) invalid[0], payload).andExpect(status().isUnprocessableEntity())
          .andExpect(jsonPath("$.code").value("LLM_FUNCTION_POLICY_INVALID"));
    }
    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy"
        + " where organization_id=?", Integer.class, orgA)).as("ningún inválido guardó").isZero();
  }

  @Test
  void anUnknownFunctionInThePathIsRejected() throws Exception {
    putPolicy(orgA, "nada", policyBody("OFF")).andExpect(status().isUnprocessableEntity());
  }

  @Test
  void anIfMatchWithAStaleVersionIsAConflict() throws Exception {
    putPolicy(orgA, "tutor", policyBody("ORGANIZATION")).andExpect(status().isOk());

    send(orgA, put(BASE + "/tutor").header("If-Match", 0).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(policyBody("ORGANIZATION")))).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CONFLICT"));
    send(orgA, put(BASE + "/tutor").header("If-Match", 1).contentType(MediaType.APPLICATION_JSON)
        .content(json.writeValueAsString(policyBody("ORGANIZATION")))).andExpect(status().isOk())
        .andExpect(jsonPath("$.version").value(2));
  }

  @Test
  void deletePendingKeepsTheRowAndLogsCancelled() throws Exception {
    putPolicy(orgA, "tutor", policyBody("OFF")).andExpect(status().isOk());

    send(orgA, delete(BASE + "/tutor/pending").param("reason", "me equivoqué")).andExpect(status().isOk())
        .andExpect(jsonPath("$.pending_mode").doesNotExist())
        .andExpect(jsonPath("$.pending_effective_at").doesNotExist())
        .andExpect(jsonPath("$.mode").value("ORGANIZATION"));

    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy where organization_id=?"
        + " and function='tutor' and pending_mode is null and pending_effective_at is null"
        + " and pending_requested_by is null and pending_requested_at is null", Integer.class, orgA))
        .as("la fila sigue con los pending_* vacíos").isEqualTo(1);
    assertThat(historyCount(orgA, "tutor", "CANCELLED")).isEqualTo(1);
    assertThat(jdbc.queryForObject("select reason from llm.function_availability_policy_history"
        + " where organization_id=? and function='tutor' and action='CANCELLED'", String.class, orgA))
        .isEqualTo("me equivoqué");

    send(orgA, delete(BASE + "/tutor/pending")).andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("CONFLICT"));
  }

  @Test
  void historyComesNewestFirst() throws Exception {
    putPolicy(orgA, "tutor", policyBody("OFF")).andExpect(status().isOk());
    send(orgA, delete(BASE + "/tutor/pending")).andExpect(status().isOk());
    putPolicy(orgA, "tutor", policyBody("ORGANIZATION")).andExpect(status().isOk());

    send(orgA, get(BASE + "/tutor/history")).andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(3))
        .andExpect(jsonPath("$.items[0].action").value("CHANGED"))
        .andExpect(jsonPath("$.items[1].action").value("CANCELLED"))
        .andExpect(jsonPath("$.items[1].mode").value("OFF"))
        .andExpect(jsonPath("$.items[2].action").value("SCHEDULED"))
        .andExpect(jsonPath("$.items[2].reason").value("prueba del IT"))
        .andExpect(jsonPath("$.items[2].changed_by").value(GatewayHeaders.ADMIN.toString()))
        .andExpect(jsonPath("$.items[2].fallback_to_organization").value(true))
        .andExpect(jsonPath("$.items[2].ai_hold_hours").value(72));
  }

  @Test
  void anotherOrganizationNeitherSeesNorChangesThePolicy() throws Exception {
    putPolicy(orgA, "tutor", policyBody("OFF")).andExpect(status().isOk());

    send(orgB, get(BASE)).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.function=='TUTOR')].is_default").value(true));
    send(orgB, get(BASE + "/tutor/history")).andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(0));
    send(orgB, delete(BASE + "/tutor/pending")).andExpect(status().isConflict());
    putPolicy(orgB, "tutor", policyBody("ORGANIZATION")).andExpect(status().isOk());

    send(orgA, get(BASE)).andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.function=='TUTOR')].pending_mode").value("OFF"));
    assertThat(historyCount(orgA, "tutor", "CANCELLED")).as("B no canceló lo de A").isZero();
  }

  @Test
  void aCallerWithoutTheCatalogPermissionsIsForbiddenOnEveryRoute() throws Exception {
    for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
        put(BASE + "/tutor").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(policyBody("ORGANIZATION"))),
        delete(BASE + "/tutor/pending"), get(BASE), get(BASE + "/tutor/history"),
        get(BASE + "/tutor/impact").param("mode", "OFF")}) {
      mvc.perform(as(orgA, "TEACHER", request)).andExpect(status().isForbidden());
    }
    assertThat(jdbc.queryForObject("select count(*) from llm.function_availability_policy"
        + " where organization_id=?", Integer.class, orgA)).isZero();
  }

  @Test
  void impactCountsTheCoursesAndKeysOfTheOrganizationOnly() throws Exception {
    UUID withKey = UUID.randomUUID();
    UUID withoutKey = UUID.randomUUID();
    UUID foreign = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?),(?,?),(?,?)",
        withKey, orgA, withoutKey, orgA, foreign, orgB);
    for (UUID course : new UUID[] {withKey, foreign}) {
      jdbc.update("insert into llm.personal_key_course_activation(owner_user_id,course_cohort_id,function,"
          + "model_deployment_id,enabled) values (?,?,?,?,true)", UUID.randomUUID(), course, "moderator",
          fakeDeployment("tutor"));
    }
    jdbc.update("insert into llm.personal_key_course_activation(owner_user_id,course_cohort_id,function,"
        + "model_deployment_id,enabled) values (?,?,?,?,true)", UUID.randomUUID(), withKey, "code_agent",
        fakeDeployment("tutor"));
    jdbc.update("insert into llm.course_function_policy(organization_id,course_cohort_id,function,mode,"
        + "fallback_to_org,ai_hold_hours,version,active,updated_at) values (?,?,?, 'ORGANIZATION',true,72,1,true,now())",
        orgA, withoutKey, "moderator");

    send(orgA, get(BASE + "/moderator/impact").param("mode", "OFF")).andExpect(status().isOk())
        .andExpect(jsonPath("$.function").value("MODERATOR"))
        .andExpect(jsonPath("$.mode").value("OFF"))
        .andExpect(jsonPath("$.courses_affected").value(1))
        .andExpect(jsonPath("$.courses_without_tutor").value(1))
        .andExpect(jsonPath("$.teacher_keys_affected").value(1))
        .andExpect(jsonPath("$.dependent_functions[0].function").value("TUTOR"))
        .andExpect(jsonPath("$.dependent_functions[0].courses").value(1))
        .andExpect(jsonPath("$.dependent_functions[1].function").value("AGENT"));
    send(orgA, get(BASE + "/moderator/impact").param("mode", "teacher_key_only")).andExpect(status().isOk())
        .andExpect(jsonPath("$.courses_affected").value(0))
        .andExpect(jsonPath("$.courses_without_tutor").value(0))
        .andExpect(jsonPath("$.teacher_keys_affected").value(0));
    send(orgA, get(BASE + "/code_agent/impact").param("mode", "OFF")).andExpect(status().isOk())
        .andExpect(jsonPath("$.teacher_keys_affected").value(1));
    send(orgA, get(BASE + "/evaluator/impact").param("mode", "OFF")).andExpect(status().isOk())
        .andExpect(jsonPath("$.courses_affected").value(2))
        .andExpect(jsonPath("$.courses_without_tutor").doesNotExist())
        .andExpect(jsonPath("$.dependent_functions").isEmpty());
    send(orgA, get(BASE + "/moderator/impact").param("mode", "APAGADA")).andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_POLICY_INVALID"));
    send(orgA, get(BASE + "/agent/impact").param("mode", "OFF")).andExpect(status().isOk())
        .andExpect(jsonPath("$.function").value("AGENT"))
        .andExpect(jsonPath("$.dependent_functions").isEmpty());
    send(orgA, get(BASE + "/tutor/impact")).andExpect(status().isBadRequest());
  }

  @Test
  void teacherKeyOnlyModeWithFallbackRequiresAnOrganizationModel() throws Exception {
    putPolicy(orgA, "evaluator", policyBody("TEACHER_KEY_ONLY"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL"))
        .andExpect(jsonPath("$.detail").value(
            "La organización no tiene un modelo habilitado para esta función: asigná uno antes de activar el respaldo."));

    putPolicy(orgA, "evaluator", policyBody("TEACHER_KEY_ONLY", "fallback_to_organization", false))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pending_mode").value("TEACHER_KEY_ONLY"))
        .andExpect(jsonPath("$.fallback_to_organization").value(true))
        .andExpect(jsonPath("$.pending_fallback_to_organization").value(false));
  }

  @Test
  void codeAgentAcceptsTeacherKeyOnlyMode() throws Exception {
    putPolicy(orgA, "code_agent", policyBody("TEACHER_KEY_ONLY", "fallback_to_organization", false))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pending_mode").value("TEACHER_KEY_ONLY"));
    send(orgA, get(BASE + "/code_agent/impact").param("mode", "TEACHER_KEY_ONLY"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("TEACHER_KEY_ONLY"));
  }

  @Test
  void codeAgentAcceptsOrganizationAndOffModes() throws Exception {
    putPolicy(orgA, "code_agent", policyBody("ORGANIZATION"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("ORGANIZATION"));

    putPolicy(orgA, "code_agent", policyBody("OFF"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.pending_mode").value("OFF"));

    send(orgA, get(BASE + "/code_agent/impact").param("mode", "ORGANIZATION"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("ORGANIZATION"));

    send(orgA, get(BASE + "/code_agent/impact").param("mode", "OFF"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.mode").value("OFF"));
  }

  @Test
  void codeAgentIsListedInPolicyList() throws Exception {
    send(orgA, get(BASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items[?(@.function == 'CODE_AGENT')]").exists());
  }
}
