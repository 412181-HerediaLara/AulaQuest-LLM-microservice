package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.transaction.annotation.Transactional;

/** El equipo de evaluación y calibración se lee por organización: credencial,
 * modelo, límites y la advertencia de familia. */
@Transactional
class EvaluationTeamReadIT extends AbstractIntegrationIT {
  private static final String URL = "/api/llm/model-assignments/evaluation-team";
  private static final UUID ADMIN = UUID.randomUUID();

  @BeforeEach
  void startWithoutTeam() {
    jdbc.update("delete from llm.function_model_config where organization_id=? and function in"
        + " ('evaluator','evaluator_b','evaluator_arbiter','calibration_copilot')", TestOrganization.ID);
  }

  private JsonNode read(int status) throws Exception {
    var response = mvc.perform(get(URL).header("X-Principal-Type", "user").header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN").contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsString());
  }

  private static JsonNode member(JsonNode team, String function) {
    for (JsonNode member : team.get("members")) {
      if (function.equals(member.get("function").asText())) {
        return member;
      }
    }
    throw new AssertionError("falta " + function);
  }

  @Test
  void anEmptyTeamListsTheFourFunctionsWithoutAModel() throws Exception {
    var team = read(200);

    assertThat(team.get("members")).hasSize(4);
    for (String function : new String[] {"evaluator", "evaluator_b", "evaluator_arbiter", "calibration_copilot"}) {
      assertThat(member(team, function).get("model_deployment_id").isNull()).as(function).isTrue();
      assertThat(member(team, function).get("limits_certified").asBoolean()).isFalse();
    }
    assertThat(team.has("warning")).isFalse();
  }

  @Test
  void showsCredentialModelLimitsAndTheSameFamilyWarning() throws Exception {
    seedFakeFunctionAssignment("evaluator", "fake-evaluator-v1");
    seedFakeFunctionAssignment("evaluator_b", "fake-evaluator-v2");
    seedFakeFunctionAssignment("evaluator_arbiter", "qwen3.8-flash");
    UUID arbiter = UUID.nameUUIDFromBytes(
        "it-fake-deployment-evaluator_arbiter-qwen3.8-flash".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    jdbc.update("update llm.model_deployments set capabilities=jsonb_build_object("
        + "'context_window_tokens',128000,'source','MANUAL') where id=?", arbiter);

    var team = read(200);

    assertThat(team.get("warning").get("code").asText()).isEqualTo("EVALUATOR_B_SAME_FAMILY");
    var second = member(team, "evaluator_b");
    assertThat(second.get("model_id").asText()).isEqualTo("fake-evaluator-v2");
    assertThat(second.get("credential_name").asText()).isEqualTo("fake");
    assertThat(second.get("credential_id").asText()).isNotBlank();
    assertThat(second.get("limits_certified").asBoolean()).isFalse();
    var judge = member(team, "evaluator_arbiter");
    assertThat(judge.get("limits_certified").asBoolean()).isTrue();
    assertThat(judge.get("limits_source").asText()).isEqualTo("MANUAL");
    assertThat(member(team, "calibration_copilot").get("model_deployment_id").isNull()).isTrue();
  }

  @Test
  void differentFamiliesRaiseNoWarning() throws Exception {
    seedFakeFunctionAssignment("evaluator", "deepseek-v4.1-flash");
    seedFakeFunctionAssignment("evaluator_b", "gpt-6-luna");

    assertThat(read(200).has("warning")).isFalse();
  }

  @Test
  void anotherOrganizationAssignmentIsNeverShown() throws Exception {
    seedFakeFunctionAssignment("evaluator_b", "gpt-6-luna");
    UUID other = UUID.fromString("a0000000-0000-4000-8000-0000000000ff");
    jdbc.update("insert into llm.function_model_config (organization_id, function, model_deployment_id, enabled,"
        + " updated_at) select ?, 'evaluator_arbiter', model_deployment_id, true, now()"
        + " from llm.function_model_config where organization_id=? and function='evaluator_b'",
        other, TestOrganization.ID);

    var team = read(200);

    assertThat(member(team, "evaluator_b").get("model_id").asText()).isEqualTo("gpt-6-luna");
    assertThat(member(team, "evaluator_arbiter").get("model_deployment_id").isNull()).isTrue();
  }

  @Test
  void aTeacherCannotReadIt() throws Exception {
    var response = mvc.perform(get(URL).header("X-Principal-Type", "user").header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", "STUDENT")).andReturn().getResponse();

    assertThat(response.getStatus()).isEqualTo(403);
  }
}
