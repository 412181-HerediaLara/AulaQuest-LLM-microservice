package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AiCallLogRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CourseModelAssignmentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Decisiones del 16/10 de punta a punta contra Postgres: "Mis keys" (HU 10110), cada docente
 * maneja solo las suyas, "Usar en este curso" en un paso (HU 10109), el evaluador anterior
 * mientras se calibra el nuevo (tarea 10137) y los fondos por key (tarea 10131). */
@Transactional
class MyKeysAndCourseSetupIT extends AbstractIntegrationIT {
  private static final String ME = "/api/llm/me";

  @Autowired private FunctionModelConfigRepository configs;
  @Autowired private CourseModelAssignmentRepository assignments;
  @Autowired private AiCallLogRepository callLog;
  @Autowired private JdbcTemplate jdbc;

  private static MockHttpServletRequestBuilder as(UUID user, String roles, MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user").header("X-User-Id", user.toString())
        .header("X-User-Roles", roles).contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(UUID user, String roles, MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(as(user, roles, request)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String body = response.getContentAsString();
    return body.isEmpty() ? json.nullNode() : json.readTree(body);
  }

  private JsonNode teacher(UUID user, MockHttpServletRequestBuilder request, int status) throws Exception {
    return call(user, "PROFESSOR", request, status);
  }

  /** Consumo de IA: lo llama el Backoffice con el ADMIN delegado, como en AiConsumptionControllerIT. */
  private JsonNode backoffice(UUID admin, MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request.header("X-Principal-Type", "service")
            .header("X-Service-Id", "backoffice-service").header("X-Service-Scopes", "llm.golden-set.manage")
            .header("X-Delegated-User", admin.toString()).header("X-Actor-Id", admin.toString())
            .header("X-User-Roles", "ADMIN").contentType(MediaType.APPLICATION_JSON))
        .andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsString());
  }

  private static List<String> values(JsonNode items, String field) {
    List<String> values = new ArrayList<>();
    items.forEach(item -> values.add(item.path(field).asText()));
    return values;
  }

  private static UUID teachingCourse() {
    UUID course = UUID.randomUUID();
    CURSOS_DEL_DOCENTE.add(course);
    return course;
  }

  private static String fakeKey(String name) {
    return "{\"provider_key\":\"fake\",\"display_name\":\"" + name + "\",\"configuration\":{},\"secrets\":{}}";
  }

  @Test
  void aTeacherUsesTheirOwnKeyInEveryCourseTheyTeachAndNobodyElseCan() throws Exception {
    UUID ana = UUID.randomUUID();
    UUID beto = UUID.randomUUID();
    UUID course = teachingCourse();
    UUID other = teachingCourse();

    assertThat(teacher(ana, get(ME + "/providers"), 200).get("items").toString()).contains("\"fake\"");
    assertThat(teacher(ana, get(ME + "/secret-store/status"), 200).has("reachable")).isTrue();
    String name = "Mi fake " + UUID.randomUUID();
    String key = teacher(ana, post(ME + "/provider-credentials").content(fakeKey(name)), 200).get("id").asText();
    assertThat(values(teacher(ana, get(ME + "/provider-credentials"), 200).get("items"), "id")).containsExactly(key);
    teacher(ana, post(ME + "/provider-credentials").content(fakeKey(name)), 409);
    // El nombre es único entre las keys de cada docente: otro docente puede repetirlo.
    teacher(beto, post(ME + "/provider-credentials").content(fakeKey(name)), 200);

    String model = teacher(ana, post(ME + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"fake-tutor-valid\"}"), 200).get("id").asText();
    var options = teacher(ana, get("/api/llm/courses/" + course + "/model-deployments"), 200).get("items");
    JsonNode mine = null;
    for (JsonNode option : options) {
      if (option.get("id").asText().equals(model)) {
        mine = option;
      }
    }
    assertThat(mine).isNotNull();
    assertThat(mine.get("mine").asBoolean()).isTrue();
    assertThat(mine.get("credential_scope").asText()).isEqualTo("USER");
    assertThat(mine.get("kind").asText()).isEqualTo("chat");
    assertThat(values(teacher(beto, get("/api/llm/courses/" + course + "/model-deployments"), 200).get("items"),
        "id")).doesNotContain(model);

    // Cada docente maneja solo las suyas.
    var foreign = teacher(beto, put("/api/llm/courses/" + course + "/model-assignments/moderator")
        .content("{\"principal_model_deployment_id\":\"" + model + "\"}"), 422);
    assertThat(foreign.get("detail").asText()).contains("otro docente");
    teacher(beto, patch(ME + "/provider-credentials/" + key).content("{\"display_name\":\"Robada\"}"), 404);
    assertThat(values(teacher(beto, get(ME + "/provider-credentials"), 200).get("items"), "id")).doesNotContain(key);

    var assigned = teacher(ana, put("/api/llm/courses/" + course + "/model-assignments/moderator")
        .content("{\"principal_model_deployment_id\":\"" + model + "\"}"), 200);
    assertThat(assigned.get("assigned_by_user_id").asText()).isEqualTo(ana.toString());
    assertThat(assigned.get("assigned_at").isNull()).isFalse();
    teacher(ana, put("/api/llm/courses/" + other + "/model-assignments/moderator")
        .content("{\"principal_model_deployment_id\":\"" + model + "\"}"), 200);
    var listed = teacher(ana, get("/api/llm/courses/" + course + "/model-assignments"), 200).get("items");
    assertThat(listed.toString()).contains(ana.toString());

    // La misma key en los dos cursos; rotarla una vez la cambia en los dos.
    var card = teacher(ana, get(ME + "/provider-credentials"), 200).get("items").get(0);
    assertThat(card.get("usage").toString()).contains(course.toString()).contains(other.toString());
    var rotated = teacher(ana, put(ME + "/provider-credentials/" + key + "/secret").content("{\"secrets\":{}}"), 200);
    assertThat(rotated.get("rotated_at").isNull()).isFalse();
    assertThat(teacher(ana, post(ME + "/provider-credentials/" + key + "/connection-test"), 200)
        .get("models").size()).isPositive();
    assertThat(teacher(ana, post(ME + "/provider-credentials/connection-test")
        .content("{\"provider_key\":\"fake\"}"), 200).get("latency_ms").isNumber()).isTrue();
    assertThat(teacher(ana, patch(ME + "/provider-credentials/" + key)
        .content("{\"display_name\":\"Mi fake renombrada " + UUID.randomUUID() + "\"}"), 200).get("id").asText())
        .isEqualTo(key);

    teacher(ana, delete(ME + "/provider-credentials/" + key), 409);
    teacher(ana, delete(ME + "/model-deployments/" + model), 409);

    // El admin no tiene "Mis keys"; un servicio tampoco.
    call(UUID.randomUUID(), "ADMIN", get(ME + "/provider-credentials"), 403);
  }

  @Test
  void usarEnEsteCursoAppliesKeyModelAndFunctionsAllOrNothing() throws Exception {
    UUID ana = UUID.randomUUID();
    UUID course = teachingCourse();
    String base = "/api/llm/courses/" + course;
    String name = "Paso único " + UUID.randomUUID();

    var applied = teacher(ana, post(base + "/ai-setup").content("{\"new_credential\":" + fakeKey(name)
        + ",\"model_id\":\"fake-tutor-valid\",\"functions\":[\"tutor\",\"moderator\"]}"), 200);
    assertThat(values(applied.get("functions"), "source")).containsExactly("COURSE", "COURSE");
    assertThat(values(applied.get("functions"), "assigned_by_user_id")).containsOnly(ana.toString());
    String key = applied.get("credential_id").asText();
    assertThat(teacher(ana, get(ME + "/provider-credentials"), 200).toString()).contains(name);
    assertThat(configs.find(ModelFunction.MODERATOR, course).orElseThrow().modelDeploymentId().toString())
        .isEqualTo(applied.get("model").get("id").asText());

    // Con una key existente, y el Evaluador queda pendiente de calibración.
    var evaluator = teacher(ana, post(base + "/ai-setup").content("{\"credential_id\":\"" + key
        + "\",\"model_id\":\"fake-evaluator-valid\",\"functions\":[\"evaluator\"]}"), 200);
    assertThat(evaluator.get("functions").get(0).get("activation_state").asText()).isEqualTo("PENDING_CALIBRATION");

    teacher(ana, post(base + "/ai-setup").content("{\"credential_id\":\"" + key + "\",\"new_credential\":"
        + fakeKey("Doble") + ",\"model_id\":\"fake-tutor-valid\",\"functions\":[\"tutor\"]}"), 422);
    teacher(UUID.randomUUID(), post(base + "/ai-setup").content("{\"credential_id\":\"" + key
        + "\",\"model_id\":\"fake-tutor-valid\",\"functions\":[\"tutor\"]}"), 404);
    call(UUID.randomUUID(), "ADMIN", post(base + "/ai-setup").content("{\"credential_id\":\"" + key
        + "\",\"model_id\":\"fake-tutor-valid\",\"functions\":[\"tutor\"]}"), 403);
    teacher(ana, post("/api/llm/courses/" + UUID.randomUUID() + "/ai-setup").content("{\"credential_id\":\"" + key
        + "\",\"model_id\":\"fake-tutor-valid\",\"functions\":[\"tutor\"]}"), 403);
  }

  @Test
  void retryingUsarEnEsteCursoWithTheSameIdempotencyKeyDoesNotLoadTheKeyTwice() throws Exception {
    UUID ana = UUID.randomUUID();
    String base = "/api/llm/courses/" + teachingCourse();
    String name = "Reintento " + UUID.randomUUID();
    String body = "{\"new_credential\":" + fakeKey(name) + ",\"model_id\":\"fake-tutor-valid\",\"functions\":[\"tutor\"]}";
    String key = UUID.randomUUID().toString();

    var first = teacher(ana, post(base + "/ai-setup").header("Idempotency-Key", key).content(body), 200);
    var again = teacher(ana, post(base + "/ai-setup").header("Idempotency-Key", key).content(body), 200);

    assertThat(again.get("credential_id")).isEqualTo(first.get("credential_id"));
    assertThat(values(teacher(ana, get(ME + "/provider-credentials"), 200).get("items"), "display_name"))
        .containsOnlyOnce(name);
    // La misma clave con otro pedido no se reutiliza.
    teacher(ana, post(base + "/ai-setup").header("Idempotency-Key", key).content(body.replace("tutor\"]",
        "moderator\"]")), 422);
    // Ni con otra key: aunque la huella no la incluya, se compara con la que quedó en el almacén.
    teacher(ana, post(base + "/ai-setup").header("Idempotency-Key", key).content(body.replace("\"secrets\":{}",
        "\"secrets\":{\"apiKey\":\"otra-key\"}")), 422);
  }

  /** Sin la transacción del test: el pedido abre y deshace la suya, como en producción. */
  @Test
  @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
  void aFailedUsarEnEsteCursoLeavesNothingBehind() throws Exception {
    UUID ana = UUID.randomUUID();
    UUID course = teachingCourse();
    String failed = "No queda " + UUID.randomUUID();

    // Embeddings rechaza un modelo de chat después de guardar la key y asignar el moderador.
    var rejected = teacher(ana, post("/api/llm/courses/" + course + "/ai-setup").content("{\"new_credential\":"
        + fakeKey(failed) + ",\"model_id\":\"fake-tutor-valid\",\"functions\":[\"moderator\",\"embedding\"]}"),
        422);

    assertThat(rejected.get("detail").asText()).contains("embeddings");
    assertThat(teacher(ana, get(ME + "/provider-credentials"), 200).get("items").size()).isZero();
    assertThat(configs.courseOverrides(ModelFunction.MODERATOR, course)).isFalse();
  }

  @Test
  void whileTheNewEvaluatorIsCalibratedTheCourseKeepsThePreviousOne() throws Exception {
    UUID ana = UUID.randomUUID();
    UUID course = teachingCourse();
    String base = "/api/llm/courses/" + course;
    String key = teacher(ana, post(ME + "/provider-credentials").content(fakeKey("Evaluadores " + UUID.randomUUID())),
        200).get("id").asText();
    UUID first = UUID.fromString(teacher(ana, post(ME + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"fake-evaluator-valid\"}"), 200).get("id").asText());
    UUID second = UUID.fromString(teacher(ana, post(ME + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"fake-evaluator\"}"), 200).get("id").asText());
    var global = configs.find(ModelFunction.EVALUATOR);

    teacher(ana, put(base + "/model-assignments/evaluator")
        .content("{\"principal_model_deployment_id\":\"" + first + "\"}"), 200);
    assertThat(configs.find(ModelFunction.EVALUATOR, course)).isEqualTo(global);
    assertThat(assignments.activatePending(course, "evaluator", first)).isTrue();
    assertThat(configs.find(ModelFunction.EVALUATOR, course).orElseThrow().modelDeploymentId()).isEqualTo(first);

    teacher(ana, put(base + "/model-assignments/evaluator")
        .content("{\"principal_model_deployment_id\":\"" + second + "\"}"), 200);
    assertThat(configs.find(ModelFunction.EVALUATOR, course).orElseThrow().modelDeploymentId()).isEqualTo(first);
    assertThat(configs.courseOverrides(ModelFunction.EVALUATOR, course)).isTrue();

    assertThat(assignments.activatePending(course, "evaluator", second)).isTrue();
    assertThat(configs.find(ModelFunction.EVALUATOR, course).orElseThrow().modelDeploymentId()).isEqualTo(second);

    assertThat(teacher(ana, delete(base + "/model-assignments/evaluator"), 200).get("source").asText())
        .isEqualTo("GLOBAL");
    assertThat(configs.find(ModelFunction.EVALUATOR, course)).isEqualTo(global);
  }

  @Test
  void eachGlobalKeyHasItsOwnFundsAndConsumption() throws Exception {
    UUID admin = UUID.randomUUID();
    String name = "Groq A " + UUID.randomUUID();
    String key = call(admin, "ADMIN", post("/api/llm/admin/provider-credentials").content(fakeKey(name)), 200)
        .get("id").asText();

    var declared = backoffice(admin, put("/api/llm/admin/consumption/credentials/" + key + "/funds")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .content("{\"amount_usd\":\"25.5\",\"reason\":\"Carga de la cuenta A\"}"), 200);
    assertThat(new BigDecimal(declared.get("funded_usd").asText())).isEqualByComparingTo("25.5");

    callLog.save(new AiCallEntry(Instant.now(),
        new AiCallEntry.Call(ModelFunction.TUTOR, "fake", "fake-tutor-valid", UUID.fromString(key)),
        AiCallAttribution.NONE, null,
        new AiCallEntry.Measure(10, 20, new BigDecimal("0.5000"), 120L, "OK", 1),
        new AiCallEntry.Trace("req-funds", null)));
    assertThat(jdbc.queryForObject("select credential_scope::text from llm.ai_call_log where request_id='req-funds'",
        String.class)).isEqualTo("GLOBAL");

    JsonNode item = null;
    for (JsonNode candidate : backoffice(admin, get("/api/llm/admin/consumption/credentials"), 200).get("items")) {
      if (candidate.get("credential_id").asText().equals(key)) {
        item = candidate;
      }
    }
    assertThat(item).isNotNull();
    assertThat(new BigDecimal(item.get("consumed_usd").asText())).isEqualByComparingTo("0.5");
    assertThat(new BigDecimal(item.get("remaining_usd").asText())).isEqualByComparingTo("25.0");
    assertThat(item.get("display_name").asText()).isEqualTo(name);

    backoffice(admin, put("/api/llm/admin/consumption/credentials/" + UUID.randomUUID() + "/funds")
        .header("Idempotency-Key", UUID.randomUUID().toString())
        .content("{\"amount_usd\":\"1\",\"reason\":\"No existe\"}"), 404);
    teacher(UUID.randomUUID(), get("/api/llm/admin/consumption/credentials"), 403);
  }
}
