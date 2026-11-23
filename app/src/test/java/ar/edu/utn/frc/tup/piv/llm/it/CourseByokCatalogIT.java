package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.ProviderDraft;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCatalog;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashMap;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Catálogo BYOK del curso: lo que el profesor carga vale solo para su curso y solo con el
 * interruptor de la organización encendido, de punta a punta contra Postgres. */
@Transactional
class CourseByokCatalogIT extends AbstractIntegrationIT {
  @Autowired private ByokProviderService providers;
  @Autowired private ByokModelPort models;
  @Autowired private StudentKeyCatalog catalog;
  @MockitoBean private CourseRosterPort roster;

  private final UUID professor = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID otherCourse = UUID.randomUUID();

  @BeforeEach
  void seed() {
    ownCourse(course);
    ownCourse(otherCourse);
    when(roster.rolesOf(any(), any())).thenAnswer(call -> new HashMap<>());
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    teachersCanAdd(true);
  }

  private void teachersCanAdd(boolean on) {
    jdbc.update("update llm.student_key_settings set teachers_can_add = ? where organization_id = ?", on,
        TestOrganization.ID);
  }

  private String uri(UUID target, String path) {
    return "/api/llm/courses/" + target + "/student-key-catalog" + path;
  }

  private JsonNode call(UUID target, MockHttpServletRequestBuilder request, int status) throws Exception {
    IntegrationIdentityStubState.reset();
    CURSOS_DEL_DOCENTE.add(target);
    CURSOS_CON_PROFESSOR.add(target);
    var built = GatewayHeaders.humanAs(professor, "PROFESSOR").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
    var response = mvc.perform(built).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }

  private JsonNode addGroq(UUID target, int status) throws Exception {
    return call(target, post(uri(target, "/providers")).content("{\"known_id\":\"groq\"}"), status);
  }

  private JsonNode addModel(UUID target, String provider, String model, int status) throws Exception {
    return call(target, post(uri(target, "/models")).content("{\"provider\":\"" + provider + "\",\"model_id\":\""
        + model + "\",\"accept_retention\":true}"), status);
  }

  @Test
  void teacherWithoutCourseMembershipCannotAccessTheCatalog() throws Exception {
    IntegrationIdentityStubState.reset();
    var request = GatewayHeaders.humanAs(professor, "PROFESSOR").apply(get(uri(course, "")))
        .header("X-Organization-Id", TestOrganization.ID.toString());
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).isEqualTo(403);
    assertThat(response.getContentType()).startsWith("application/problem+json");
    assertThat(json.readTree(response.getContentAsString()).get("status").asInt()).isEqualTo(403);
  }
  @Test
  void withTheSwitchOffTheTeacherCannotAddButCanRemoveWhatIsAlreadyThere() throws Exception {
    JsonNode provider = addGroq(course, 201);
    JsonNode model = addModel(course, provider.get("provider").asText(), "llama-3", 201);
    teachersCanAdd(false);

    assertThat(addGroq(course, 403).toString()).contains("BYOK_CATALOG_TEACHERS_OFF");
    assertThat(addModel(course, provider.get("provider").asText(), "llama-4", 403).toString())
        .contains("BYOK_CATALOG_TEACHERS_OFF");
    assertThat(call(course, get(uri(course, "")), 200).get("teachers_can_add").asBoolean()).isFalse();
    call(course, delete(uri(course, "/models/" + model.get("deployment_id").asText())), 204);
    call(course, delete(uri(course, "/providers/" + provider.get("id").asText())), 204);
  }

  @Test
  void theCoursesCatalogIsSeenOnlyByThatCourse() throws Exception {
    JsonNode provider = addGroq(course, 201);
    JsonNode model = addModel(course, provider.get("provider").asText(), "llama-3", 201);

    JsonNode view = call(course, get(uri(course, "")), 200);
    assertThat(view.get("known")).isNotEmpty();
    assertThat(view.get("providers").get(0).get("scope").asText()).isEqualTo("COURSE");
    assertThat(view.get("providers").get(0).get("removable").asBoolean()).isTrue();
    assertThat(view.get("models").get(0).get("deployment_id").asText()).isEqualTo(model.get("deployment_id").asText());

    JsonNode policy = call(course, get("/api/llm/courses/" + course + "/student-key-policy"), 200);
    assertThat(policy.get("available_models").toString()).contains(model.get("deployment_id").asText());
    JsonNode other = call(otherCourse, get("/api/llm/courses/" + otherCourse + "/student-key-policy"), 200);
    assertThat(other.get("available_models").toString()).doesNotContain(model.get("deployment_id").asText());
    assertThat(call(otherCourse, get(uri(otherCourse, "")), 200).get("models")).isEmpty();
    assertThat(models.list(TestOrganization.ID)).noneMatch(item -> item.deploymentId().toString()
        .equals(model.get("deployment_id").asText()));
  }

  @Test
  void anotherCoursesProviderOrModelIsNotFound() throws Exception {
    JsonNode provider = addGroq(course, 201);
    JsonNode model = addModel(course, provider.get("provider").asText(), "llama-3", 201);

    call(otherCourse, delete(uri(otherCourse, "/providers/" + provider.get("id").asText())), 404);
    call(otherCourse, delete(uri(otherCourse, "/models/" + model.get("deployment_id").asText())), 404);
    call(course, delete(uri(course, "/models/" + UUID.randomUUID())), 404);
  }

  @Test
  void anOrganizationProviderWithTheSameUrlIsReusedAndCannotBeRemovedByTheCourse() throws Exception {
    var existing = providers.createProvider(TestOrganization.ID, null, new ProviderDraft("groq", null, null), TEACHER);

    JsonNode reused = addGroq(course, 200);

    assertThat(reused.get("id").asText()).isEqualTo(existing.id().toString());
    assertThat(reused.get("scope").asText()).isEqualTo("ORGANIZATION");
    call(course, delete(uri(course, "/providers/" + existing.id())), 404);
    addModel(course, existing.provider(), "llama-3", 201);
  }

  @Test
  void theOrganizationProviderWinsOverTheCourseOneWithTheSameUrl() throws Exception {
    JsonNode ofCourse = addGroq(course, 201);
    var ofOrganization = providers.createProvider(TestOrganization.ID, null, new ProviderDraft("groq", null, null), TEACHER);

    JsonNode again = addGroq(course, 200);

    assertThat(again.get("id").asText()).isEqualTo(ofOrganization.id().toString())
        .isNotEqualTo(ofCourse.get("id").asText());
    assertThat(again.get("scope").asText()).isEqualTo("ORGANIZATION");
  }

  @Test
  void aModelOfAProviderOutsideTheCatalogOrTheLimitsAreUnprocessable() throws Exception {
    addModel(course, "api-nowhere-example-com", "m", 422);
    for (int i = 0; i < 10; i++) {
      call(course, post(uri(course, "/providers")).content("{\"label\":\"P" + i + "\",\"base_url\":\"https://p" + i
          + ".example.com/v1\"}"), 201);
    }
    JsonNode over = call(course, post(uri(course, "/providers"))
        .content("{\"label\":\"P11\",\"base_url\":\"https://p11.example.com/v1\"}"), 422);
    assertThat(over.toString()).contains("\"max\":10");
  }

  private String pinBody(String provider, String deployment) {
    return "{\"practice_mode\":\"STUDENT_ONLY\",\"models\":[{\"provider\":\"" + provider
        + "\",\"function\":\"code_agent\",\"deployment_id\":\"" + deployment + "\"}]}";
  }

  @Test
  void removingAModelOfTheCourseUnpinsItFromThatCoursePolicy() throws Exception {
    String name = addGroq(course, 201).get("provider").asText();
    String deployment = addModel(course, name, "openai/gpt-oss-20b", 201).get("deployment_id").asText();
    String policy = "/api/llm/courses/" + course + "/student-key-policy";
    call(course, put(policy).content(pinBody(name, deployment)), 200);
    assertThat(call(course, get(policy), 200).get("models")).hasSize(1);

    call(course, delete(uri(course, "/models/" + deployment)), 204);

    assertThat(call(course, get(policy), 200).get("models")).isEmpty();
  }

  @Test
  void removingAProviderOfTheCourseUnpinsItsModels() throws Exception {
    JsonNode provider = addGroq(course, 201);
    String name = provider.get("provider").asText();
    String deployment = addModel(course, name, "accounts/fireworks/models/llama-v3p1-8b-instruct", 201)
        .get("deployment_id").asText();
    String policy = "/api/llm/courses/" + course + "/student-key-policy";
    call(course, put(policy).content(pinBody(name, deployment)), 200);

    call(course, delete(uri(course, "/providers/" + provider.get("id").asText())), 204);

    assertThat(call(course, get(policy), 200).get("models")).isEmpty();
  }

  @Test
  void aModelRemovedByTheAdminStaysPinnedAsInvalid() throws Exception {
    admin(post("/api/llm/admin/byok-providers").content("{\"known_id\":\"groq\"}"), 201);
    JsonNode model = admin(post("/api/llm/admin/byok-models/catalog").content(
        "{\"provider\":\"api-groq-com\",\"model_id\":\"qwen/qwen3.8-27b\",\"accept_retention\":true}"), 201);
    String deployment = model.get("deployment_id").asText();
    String policy = "/api/llm/courses/" + course + "/student-key-policy";
    call(course, put(policy).content(pinBody("api-groq-com", deployment)), 200);

    admin(delete("/api/llm/admin/byok-models/catalog/" + deployment), 204);

    JsonNode after = call(course, get(policy), 200);
    assertThat(after.get("models")).hasSize(1);
    assertThat(after.get("models").get(0).get("valid").asBoolean()).isFalse();
  }

  private JsonNode admin(MockHttpServletRequestBuilder request, int status) throws Exception {
    var built = GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
    var response = mvc.perform(built).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }

  private JsonNode other(UUID target, String url, int status) throws Exception {
    return call(target, post(uri(target, "/providers")).content("{\"label\":\"Mi\",\"base_url\":\"" + url + "\"}"),
        status);
  }

  @Test
  void theSameHostWithAnotherUrlIs409AcrossCoursesAndAgainstTheAdminWithAndWithoutModels() throws Exception {
    String a = "https://llm.example.org/team-a/v1";
    JsonNode provider = other(course, a, 201);
    other(otherCourse, "https://llm.example.org/team-b/v1", 409);
    admin(post("/api/llm/admin/byok-providers").content("{\"label\":\"x\",\"base_url\":\"https://llm.example.org/team-b/v1\"}"),
        409);
    addModel(course, provider.get("provider").asText(), "m1", 201);
    other(otherCourse, "https://llm.example.org/team-b/v1", 409);
    admin(post("/api/llm/admin/byok-providers").content("{\"label\":\"x\",\"base_url\":\"https://llm.example.org/team-b/v1\"}"),
        409);
    // La misma URL en otro curso no se reutiliza ni se expone: crea el suyo y no ve los ajenos.
    JsonNode own = other(otherCourse, a, 201);
    assertThat(own.get("id").asText()).isNotEqualTo(provider.get("id").asText());
    assertThat(call(otherCourse, get(uri(otherCourse, "")), 200).get("providers")).hasSize(1);
    assertThat(admin(get("/api/llm/admin/byok-providers"), 200).get("providers")).isEmpty();
  }

  @Test
  void theAdminSeesAndSwitchesOffAProviderOnlyOfACourseWhichCutsItsAdmission() throws Exception {
    JsonNode provider = other(course, "https://llm.example.org/team-a/v1", 201);
    String name = provider.get("provider").asText();
    String deployment = addModel(course, name, "m1", 201).get("deployment_id").asText();
    String policy = "/api/llm/courses/" + course + "/student-key-policy";
    String pin = "{\"practice_mode\":\"STUDENT_ONLY\",\"models\":[{\"provider\":\"" + name
        + "\",\"function\":\"code_agent\",\"deployment_id\":\"" + deployment + "\"}]}";
    String switches = "/api/llm/admin/student-keys/providers";

    JsonNode listed = null;
    for (JsonNode item : admin(get(switches), 200).get("providers")) {
      listed = name.equals(item.get("provider").asText()) ? item : listed;
    }
    assertThat(listed).isNotNull();
    assertThat(listed.get("enabled").asBoolean()).isTrue();
    assertThat(admin(get("/api/llm/admin/byok-models"), 200).get("models").toString()).doesNotContain(deployment);
    assertThat(catalog.admittedIds(TestOrganization.ID, java.util.List.of(course))).contains(name);

    admin(put(switches + "/" + name).content("{\"enabled\":false}"), 200);

    assertThat(catalog.admittedIds(TestOrganization.ID, java.util.List.of(course))).doesNotContain(name);
    call(course, put(policy).content(pin), 422);
  }

  @Test
  void anOrganizationModelTakesOverTheCourseCopyAndItsPinInsteadOfShowingItTwice() throws Exception {
    // El curso cargó Groq y el modelo antes que la organización: quedan dos filas "api-groq-com".
    teachersCanAdd(true);
    addGroq(course, 201);
    String copy = addModel(course, "api-groq-com", "openai/gpt-oss-120b", 201).get("deployment_id").asText();
    String policy = "/api/llm/courses/" + course + "/student-key-policy";
    call(course, put(policy).content(pinBody("api-groq-com", copy)), 200);
    admin(post("/api/llm/admin/byok-providers").content("{\"known_id\":\"groq\"}"), 201);

    String own = admin(post("/api/llm/admin/byok-models/catalog").content(
        "{\"provider\":\"api-groq-com\",\"model_id\":\"openai/gpt-oss-120b\",\"accept_retention\":true}"), 201)
        .get("deployment_id").asText();

    JsonNode pinned = call(course, get(policy), 200).get("models");
    assertThat(pinned).hasSize(1);
    assertThat(pinned.get(0).get("deployment_id").asText()).isEqualTo(own).isNotEqualTo(copy);
    JsonNode repeated = addModel(course, "api-groq-com", "openai/gpt-oss-120b", 409);
    assertThat(repeated.get("code").asText()).isEqualTo("CONFLICT");
    assertThat(repeated.get("params").get("scope").asText()).isEqualTo("ORGANIZATION");
  }

  @Test
  void aModelRepeatedInTheSameCourseSaysItIsInTheCourse() throws Exception {
    teachersCanAdd(true);
    addGroq(course, 201);
    addModel(course, "api-groq-com", "llama-3", 201);

    JsonNode repeated = addModel(course, "api-groq-com", "llama-3", 409);

    assertThat(repeated.get("params").get("scope").asText()).isEqualTo("COURSE");
  }
}
