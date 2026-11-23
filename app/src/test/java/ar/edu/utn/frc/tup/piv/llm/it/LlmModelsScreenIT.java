package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Backoffice → IA → Modelos LLM: el Tutor y el Evaluador muestran el modelo que
 * el Gateway invoca aunque esté archivado como candidato o sin
 * {@code evaluator_state='ACTIVE'}. Transaccional para no cambiar asignaciones de otros ITs. */
@Transactional
class LlmModelsScreenIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin";

  private static final UUID ADMIN = UUID.randomUUID();

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user").header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN").contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode body(MockHttpServletRequestBuilder request) throws Exception {
    String content = mvc.perform(admin(request)).andExpect(status().isOk()).andReturn().getResponse()
        .getContentAsString();
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }

  private UUID modelOfANewCredential(String modelId) throws Exception {
    String credential = body(post(BASE + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Modelos " + UUID.randomUUID()
            + "\",\"configuration\":{},\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234a91F\"}}")).get("id").asText();
    return UUID.fromString(body(post(BASE + "/provider-credentials/" + credential + "/models")
        .content("{\"model_id\":\"" + modelId + "\"}")).get("id").asText());
  }

  private List<String> listedModels() throws Exception {
    List<String> ids = new ArrayList<>();
    body(get(BASE + "/provider-credentials")).path("items")
        .forEach(card -> card.path("models").forEach(model -> ids.add(model.path("id").asText())));
    return ids;
  }

  private void assign(String function, UUID deployment) {
    jdbc.update("insert into llm.function_model_config(organization_id, function,model_deployment_id,enabled,updated_at)"
        + " values('a0000000-0000-4000-8000-000000000001'::uuid, ?,?,true,now()) on conflict(organization_id,function) do update set"
        + " model_deployment_id=excluded.model_deployment_id,enabled=true", function, deployment);
  }

  private void archiveAsCandidate(UUID deployment) {
    jdbc.update("update llm.model_deployments set candidate_archived_at=now() where id=?", deployment);
  }

  @Test
  void aModelArchivedAsCandidateStaysListedWhileAFunctionUsesIt() throws Exception {
    UUID tutor = modelOfANewCredential("fake-tutor-valid");
    UUID unused = modelOfANewCredential("fake-tutor-valid");
    assign("tutor", tutor);

    archiveAsCandidate(tutor);
    archiveAsCandidate(unused);

    assertThat(listedModels()).contains(tutor.toString()).doesNotContain(unused.toString());
  }

  @Test
  void theCoursePreviousEvaluatorStaysListedWhileTheNewOneAwaitsCalibration() throws Exception {
    UUID previous = modelOfANewCredential("fake-evaluator");
    UUID pending = modelOfANewCredential("fake-evaluator");
    jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id,"
        + "activation_state,previous_model_deployment_id) values(?,'evaluator',?,'PENDING_CALIBRATION',?)",
        ownedCourse(), pending, previous);

    archiveAsCandidate(previous);

    assertThat(listedModels()).contains(previous.toString(), pending.toString());
  }

  @Test
  void anArchivedModelInUseNeitherTakesASlotNorAnswersARegistration() throws Exception {
    String credential = body(post(BASE + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Cupo " + UUID.randomUUID()
            + "\",\"configuration\":{},\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234a91F\"}}")).get("id").asText();
    String models = BASE + "/provider-credentials/" + credential + "/models";
    List<UUID> archived = new ArrayList<>();
    for (String model : List.of("fake-a", "fake-b", "fake-c")) {
      UUID id = UUID.fromString(body(post(models).content("{\"model_id\":\"" + model + "\"}")).get("id").asText());
      assign(List.of("tutor", "moderator", "generator").get(archived.size()), id);
      archiveAsCandidate(id);
      archived.add(id);
    }

    UUID fresh = UUID.fromString(body(post(models).content("{\"model_id\":\"fake-a\"}")).get("id").asText());

    assertThat(fresh).isNotIn(archived);
  }

  // Contrato 4.125.0: ya no hay tope de 3 modelos por credencial, así que
  // registrar 3 no recorta lo que ofrece el descubrimiento.
  @Test
  void withThreeRegisteredModelsTheProviderStillOffersItsWholeCatalog() throws Exception {
    String credential = body(post(BASE + "/provider-credentials").content(
        "{\"provider_key\":\"fake\",\"display_name\":\"Lleno " + UUID.randomUUID()
            + "\",\"configuration\":{},\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234a91F\"}}")).get("id").asText();
    String models = BASE + "/provider-credentials/" + credential + "/models";
    String test = BASE + "/provider-credentials/" + credential + "/connection-test";
    int catalog = body(post(test)).path("models").size();
    List<String> registered = List.of("fake-tutor-valid", "fake-tutor-invalid", "fake-tutor-slow");
    List<UUID> ids = new ArrayList<>();
    for (String model : registered) {
      ids.add(UUID.fromString(body(post(models).content("{\"model_id\":\"" + model + "\"}")).get("id").asText()));
    }

    List<String> offered = new ArrayList<>();
    body(post(test)).path("models").forEach(model -> offered.add(model.path("model_id").asText()));
    mvc.perform(admin(delete(BASE + "/model-deployments/" + ids.getFirst()))).andExpect(status().isNoContent());

    assertThat(catalog).isGreaterThan(registered.size());
    assertThat(offered).hasSize(catalog).containsAll(registered);
    assertThat(body(post(test)).path("models").size()).isEqualTo(catalog);
  }

  @Test
  void removingAListedModelThatAFunctionUsesAnswersWithItsUsages() throws Exception {
    UUID tutor = modelOfANewCredential("fake-tutor-valid");
    assign("tutor", tutor);
    archiveAsCandidate(tutor);

    mvc.perform(admin(delete(BASE + "/model-deployments/" + tutor))).andExpect(status().isConflict());
    assertThat(listedModels()).contains(tutor.toString());
  }

  @Test
  void theCoursePreviousEvaluatorCannotBeRemovedWhileItRules() throws Exception {
    UUID previous = modelOfANewCredential("fake-evaluator");
    UUID pending = modelOfANewCredential("fake-evaluator");
    jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id,"
        + "activation_state,previous_model_deployment_id) values(?,'evaluator',?,'PENDING_CALIBRATION',?)",
        ownedCourse(), pending, previous);

    mvc.perform(admin(delete(BASE + "/model-deployments/" + previous))).andExpect(status().isConflict());
    assertThat(listedModels()).contains(previous.toString());
  }

  @Test
  void theCredentialOfTheCoursePreviousEvaluatorCannotBeRemovedWhileItRules() throws Exception {
    UUID previous = modelOfANewCredential("fake-evaluator");
    UUID pending = modelOfANewCredential("fake-evaluator");
    jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id,"
        + "activation_state,previous_model_deployment_id) values(?,'evaluator',?,'PENDING_CALIBRATION',?)",
        ownedCourse(), pending, previous);
    UUID credential = jdbc.queryForObject(
        "select credential_id from llm.model_deployments where id=?", UUID.class, previous);

    mvc.perform(admin(delete(BASE + "/provider-credentials/" + credential))).andExpect(status().isConflict());
    assertThat(jdbc.queryForObject("select state::text from llm.provider_credentials where id=?",
        String.class, credential)).isEqualTo("ACTIVE");
  }

  @Test
  void anArchivedModelNoFunctionUsesIsGone() throws Exception {
    UUID unused = modelOfANewCredential("fake-tutor-valid");
    archiveAsCandidate(unused);

    mvc.perform(admin(delete(BASE + "/model-deployments/" + unused))).andExpect(status().isNotFound());
  }

  @Test
  void withoutAnActiveEvaluatorTheConfiguredOneIsShown() throws Exception {
    UUID evaluator = modelOfANewCredential("fake-evaluator");
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE' where evaluator_state='ACTIVE'");
    assign("evaluator", evaluator);

    assertThat(body(get(BASE + "/evaluator-models/active")).path("id").asText()).isEqualTo(evaluator.toString());

    jdbc.update("update llm.function_model_config set enabled=false where function='evaluator'");
    assertThat(body(get(BASE + "/evaluator-models/active")).isNull()).isTrue();
  }

  @Test
  void anActiveEvaluatorStillWinsOverTheConfiguration() throws Exception {
    UUID active = modelOfANewCredential("fake-evaluator");
    UUID configured = modelOfANewCredential("fake-evaluator");
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE' where evaluator_state='ACTIVE'");
    jdbc.update("update llm.model_deployments set evaluator_state='ACTIVE' where id=?", active);
    assign("evaluator", configured);

    assertThat(body(get(BASE + "/evaluator-models/active")).path("id").asText()).isEqualTo(active.toString());
  }

  // Un curso con asignación siempre está registrado en su organización (PR 2).
  private UUID ownedCourse() {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    return course;
  }
}
