package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Modo A de punta a punta contra Postgres real (V198) y el proveedor fake:
 * validación previa, propuesta, confirmación, un trabajo activo y bloqueo. */
@TestPropertySource(properties = {
    "llm.evaluation.detailed-prompt.enabled=true",
    "llm.evaluation.detailed-prompt.poll-delay-ms=3600000"})
class RubricAssistIT extends AbstractIntegrationIT {
  private static final String DIMS = """
      [{"key":"autonomia","name":"Autonomía","weight":60,"description":"Razona y prueba antes de pedir ayuda"},
       {"key":"claridad","name":"Claridad","weight":40,"description":"Explica su duda con claridad y contexto"}]""";
  private static final String PROMPT = "Evaluá si el alumno razona antes de pedir código, si prueba ideas propias"
      + " y si explica su duda con claridad.";

  @Autowired private AuthoringJobRunner runner;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void authoringModel() {
    seedFakeFunctionAssignment("generator", FakeProviderAdapter.EVALUATOR_AUTHORING_MODEL_ID);
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  private String path(UUID course, String tail) {
    return "/api/llm/courses/" + course + "/rubric-authoring/" + tail;
  }

  private String body(String prompt, UUID preflightId) {
    ObjectNode node = json.createObjectNode();
    node.put("user_prompt", prompt);
    try {
      node.set("dimensions", json.readTree(DIMS));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    if (preflightId != null) {
      node.put("preflight_id", preflightId.toString());
    }
    return node.toString();
  }

  private org.springframework.test.web.servlet.ResultActions request(UUID course, String tail, String content)
      throws Exception {
    return mvc.perform(asHumanTeacher(post(path(course, tail)), course).content(content));
  }

  private JsonNode read(UUID course, String tail) throws Exception {
    return body(mvc.perform(asHumanTeacher(get(path(course, tail)), course)).andExpect(status().isOk()));
  }

  private void drain() {
    while (runner.runNext()) {
      // Corre lo encolado por este y otros tests del mismo contexto.
    }
  }

  private void seedCertifiedCalibrationTarget() {
    var encrypted = crypto.encrypt("{}");
    UUID credentialId = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name, public_configuration,"
            + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE')",
        credentialId, "rubric-assist-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    // El evaluador en uso gana sobre el objetivo de calibración: se aparta el que dejó otro IT.
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE' where evaluator_state='ACTIVE'");
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state, calibration_target) values (?, ?, 'fake', '1', ?,"
            + " 'provider-managed', cast(? as jsonb), 'CANDIDATE', true)",
        UUID.randomUUID(), credentialId, "rubric-assist-model-" + credentialId,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
  }

  @Test
  void preflightProposalAndConfirmationGoEndToEnd() throws Exception {
    UUID course = UUID.randomUUID();
    var queued = body(request(course, "preflights", body(PROMPT, null)).andExpect(status().isAccepted()));
    assertThat(queued.path("status").asText()).isEqualTo("QUEUED");
    request(course, "preflights", body(PROMPT, null)).andExpect(status().isConflict());
    drain();
    String preflightId = queued.path("id").asText();
    var preflight = read(course, "preflights/" + preflightId);
    assertThat(preflight.path("status").asText()).isEqualTo("COMPLETED");
    assertThat(preflight.path("result").path("sufficient").asBoolean()).isTrue();

    request(course, "proposals", body(PROMPT + " Otro pedido.", UUID.fromString(preflightId)))
        .andExpect(status().isConflict());
    var proposalQueued = body(request(course, "proposals", body(PROMPT, UUID.fromString(preflightId)))
        .andExpect(status().isAccepted()));
    drain();
    var proposal = read(course, "proposals/" + proposalQueued.path("id").asText());
    assertThat(proposal.path("status").asText()).isEqualTo("COMPLETED");
    JsonNode bundle = proposal.path("result");
    assertThat(bundle.path("golden_cases")).hasSize(3);
    assertThat(bundle.path("provenance").path("origin").asText()).isEqualTo("AI_ASSISTED");

    seedCertifiedCalibrationTarget();
    ObjectNode confirmation = json.createObjectNode();
    confirmation.put("origin", "AI_ASSISTED").put("rubric_name", "Asistida").put("user_prompt", PROMPT);
    confirmation.set("bundle", bundle);
    var created = body(mvc.perform(asHumanTeacher(post(path(course, "confirmations")), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(confirmation.toString()))
        .andExpect(status().isCreated()));
    assertThat(created.path("state").asText()).isNotBlank();
    assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_authoring_jobs where course_cohort_id = ?"
        + " and kind in ('RUBRIC_PREFLIGHT', 'RUBRIC_BUNDLE_PROPOSAL') and input is null", Integer.class, course))
        .isEqualTo(2);
  }

  @Test
  void threeInsufficientPreflightsInARowBlockTheTeacher() throws Exception {
    UUID course = UUID.randomUUID();
    String insufficient = body(PROMPT + " FAKE_INSUFICIENTE", null);
    for (int i = 0; i < 3; i++) {
      request(course, "preflights", insufficient).andExpect(status().isAccepted());
      drain();
    }

    var lock = read(course, "lock");
    assertThat(lock.path("blocked").asBoolean()).isTrue();
    assertThat(lock.path("attempts_used").asInt()).isEqualTo(3);
    var blocked = body(request(course, "preflights", body(PROMPT, null))
        .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After")));
    assertThat(blocked.path("code").asText()).isEqualTo("EVALUATION_AUTHORING_BLOCKED");
    assertThat(blocked.path("blocked_until").asText()).isNotBlank();

    jdbc.update("update llm.evaluator_authoring_jobs set finished_at = finished_at - interval '11 minutes'"
        + " where course_cohort_id = ?", course);
    assertThat(read(course, "lock").path("blocked").asBoolean()).isFalse();
    request(course, "preflights", body(PROMPT, null)).andExpect(status().isAccepted());
  }

  @Test
  void shortTextFailsWithoutQueueingAndStrangersSeeNothing() throws Exception {
    UUID course = UUID.randomUUID();
    request(course, "preflights", body("corto", null)).andExpect(status().isUnprocessableEntity());
    assertThat(jdbc.queryForObject("select count(*) from llm.evaluator_authoring_jobs where course_cohort_id = ?",
        Integer.class, course)).isZero();

    mvc.perform(asHumanTeacher(get(path(course, "preflights/" + UUID.randomUUID())), course))
        .andExpect(status().isNotFound());
    mvc.perform(asHumanTeacher(get(path(course, "lock")), UUID.randomUUID())).andExpect(status().isForbidden());
  }
}
