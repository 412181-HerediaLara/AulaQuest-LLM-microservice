package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.generator.GatewayQuestionModel;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOverrideCleanup;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyNotAllowedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.RecommendedModels;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PersonalKeyFailureException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Recorrido de la decisión del 2026-10-21 con el Gateway real y el adapter fake:
 * la key personal del docente sale solo en su generador y en el tutor de los
 * alumnos del curso donde la activó; todo lo demás, con la key del sistema. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PersonalKeyIT extends AbstractIntegrationIT {
  // El adapter fake solo responde a estos ids; el global del tutor es "fake-tutor".
  private static final String PERSONAL_TUTOR = "fake-tutor-valid";
  private static final String PERSONAL_GENERATOR = "fake-evaluator-valid";
  private static final String BROKEN = "fake-teacher-broken";

  @Autowired private ModelInvocationService models;
  @Autowired private PersonalKeyRouting personalKeys;
  @Autowired private PersonalKeyOverrideCleanup cleanup;
  @Autowired private FunctionModelConfigRepository configs;
  @Autowired private ModelDeploymentRepository deployments;
  @Autowired private ModelInvocationPort adapter;
  @Autowired private GatewayExecutor executor;
  @MockitoSpyBean private FakeProviderAdapter fake;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget budget;

  // El tope diario se reconstruye desde ai_call_log al arrancar el contexto, y todos los IT comparten la
  // base: sin esto el resultado depende del orden. El contexto se descarta al terminar la clase.
  @org.junit.jupiter.api.BeforeEach
  void roomInThePlatformCaps() {
    budget.setLimit(ModelFunction.TUTOR, new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget.Limit(Integer.MAX_VALUE, new java.math.BigDecimal("1000000")));
    budget.setLimit(ModelFunction.GENERATOR, new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget.Limit(Integer.MAX_VALUE, new java.math.BigDecimal("1000000")));
  }

  @Test
  void theTeacherKeyServesTheirGeneratorAndTheCourseTutorAndNothingElse() throws Exception {
    UUID teacher = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    CURSOS_DEL_DOCENTE.add(course);
    CURSOS_CON_PROFESSOR.add(course);
    seedFakeFunctionAssignment("generator", "fake-tutor");
    String key = createKey(teacher);
    String tutorModel = register(teacher, key, PERSONAL_TUTOR);
    String generatorModel = register(teacher, key, PERSONAL_GENERATOR);
    String keys = "/api/llm/courses/" + course + "/personal-keys";

    // Las pantallas de modelos del curso ya no ofrecen modelos de keys personales.
    var options = call(teacher, "PROFESSOR", get("/api/llm/courses/" + course + "/model-deployments"), 200);
    assertThat(options.path("items").findValuesAsText("credential_scope")).doesNotContain("USER");
    // Ni el docente ni un ADMIN ponen una key personal en una función del curso.
    String assignment = "{\"principal_model_deployment_id\":\"" + tutorModel + "\"}";
    call(teacher, "PROFESSOR", put("/api/llm/courses/" + course + "/model-assignments/tutor").content(assignment), 403);
    call(UUID.randomUUID(), "ADMIN", put("/api/llm/courses/" + course + "/model-assignments/tutor")
        .content(assignment), 422);
    call(teacher, "PROFESSOR", post("/api/llm/courses/" + course + "/ai-setup").content("{}"), 422);

    // S2: por la API solo se activa el modelo recomendado. Se prueba el rechazo y después el camino
    // feliz por HTTP: el deployment se marca con el id recomendado para activar y se vuelve al id del
    // fake, que es el que responde cuando el Gateway lo invoca.
    var rejected = call(teacher, "PROFESSOR", put(keys + "/tutor").content(model(tutorModel)), 422);
    assertThat(rejected.path("code").asText()).isEqualTo("LLM_DEPLOYMENT_KIND_MISMATCH");
    setModelId(tutorModel, recommendedModelId(ModelFunction.TUTOR));
    setModelId(generatorModel, recommendedModelId(ModelFunction.GENERATOR));
    call(teacher, "PROFESSOR", put(keys + "/tutor").content(model(tutorModel)), 200);
    call(teacher, "PROFESSOR", put(keys + "/generator").content(model(generatorModel)), 200);
    setModelId(tutorModel, PERSONAL_TUTOR);
    setModelId(generatorModel, PERSONAL_GENERATOR);
    var activated = call(teacher, "PROFESSOR", get(keys), 200).path("items");
    assertThat(activated).hasSize(2);
    assertThat(activated.get(0).path("mine").asBoolean()).isTrue();
    call(teacher, "PROFESSOR", put(keys + "/evaluator").content(model(generatorModel)), 422);

    // El otro docente ve de quién es el tutor, sin datos de la key, y no puede usar esa key.
    var seen = call(other, "PROFESSOR", get(keys), 200).path("items");
    assertThat(seen).hasSize(1);
    assertThat(seen.get(0).path("function").asText()).isEqualTo("tutor");
    assertThat(seen.get(0).path("mine").asBoolean()).isFalse();
    assertThat(seen.get(0).path("owner_user_id").asText()).isEqualTo(teacher.toString());
    assertThat(seen.get(0).has("model")).isFalse();
    call(other, "PROFESSOR", put(keys + "/generator").content(model(generatorModel)), 422);
    call(other, "PROFESSOR", get("/api/llm/me/provider-credentials"), 200).path("items")
        .forEach(card -> assertThat(card.path("id").asText()).isNotEqualTo(key));

    // Tutor de los alumnos: la key del docente. @agente y chat del material: el sistema.
    assertThat(tutor(course, AiCallDomain.TUTOR)).isEqualTo(PERSONAL_TUTOR);
    assertThat(tutor(course, AiCallDomain.AGENT)).isEqualTo("fake-tutor");
    assertThat(tutor(course, AiCallDomain.RAG)).isEqualTo("fake-tutor");
    assertThat(tutor(UUID.randomUUID(), AiCallDomain.TUTOR)).isEqualTo("fake-tutor");

    // Generador: el del docente que pide; otro docente, el global.
    assertThat(generate(course, teacher)).isEqualTo(PERSONAL_GENERATOR);
    assertThat(generate(course, other)).isEqualTo("fake-tutor");

    // El Gateway frena la key personal en cualquier otra llamada (evaluador, moderación, embeddings).
    UUID personalCredential = UUID.fromString(key);
    for (AiCallDomain system : List.of(AiCallDomain.EVALUATOR, AiCallDomain.MODERATION, AiCallDomain.RAG)) {
      assertThatThrownBy(() -> AiCallScope.with(new AiCallAttribution(system, course, teacher),
          () -> executor.run(new GatewayExecutor.Spec<>(new GatewayExecutor.Target(ModelFunction.EVALUATOR, "fake",
              PERSONAL_TUTOR, personalCredential), new GatewayExecutor.Execution<>(1, Duration.ofSeconds(1),
              new GatewayExecutor.Callbacks<>(() -> "never", text -> new int[] {0, 0}, text -> { })),
              new GatewayExecutor.FailurePolicy("t", "f", ModelTimeoutException::new, false),
              AiCallScope.current())))).as(system.name()).isInstanceOf(PersonalKeyNotAllowedException.class);
    }

    // Si la key del docente falla en el tutor, el alumno sigue con el del sistema.
    String broken = register(teacher, key, BROKEN);
    doThrow(new ProviderException("SYNTHETIC", "rechazada", null, ProviderFailure.http(401)))
        .when(fake).invoke(any(), argThat(invocation -> BROKEN.equals(invocation.modelId())));
    activate(teacher, course, "tutor", broken);
    assertThat(tutor(course, AiCallDomain.TUTOR)).isEqualTo("fake-tutor");
    // En el generador, error explicado y nunca la key del sistema.
    activate(teacher, course, "generator", broken);
    assertThatThrownBy(() -> generate(course, teacher)).isInstanceOf(PersonalKeyFailureException.class);

    // Otro docente que no es GESTOR ya no saca el tutor del dueño (403); lo saca el dueño. Quitar la key
    // desactiva sus activaciones (baja lógica).
    call(other, "PROFESSOR", delete(keys + "/tutor"), 403);
    call(teacher, "PROFESSOR", delete(keys + "/tutor"), 204);
    assertThat(tutor(course, AiCallDomain.TUTOR)).isEqualTo("fake-tutor");
    call(teacher, "PROFESSOR", delete("/api/llm/me/provider-credentials/" + key), 200);
    assertThat(call(teacher, "PROFESSOR", get(keys), 200).path("items")).isEmpty();
    call(teacher, "PROFESSOR", put("/api/llm/courses/" + UUID.randomUUID() + "/personal-keys/tutor")
        .content(model(tutorModel)), 403);
  }

  @Test
  void theStartupCleanupMovesOldCourseOverridesToTheSystemAndKeepsTheKeyForTheTeacher() throws Exception {
    UUID teacher = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    ownCourse(course); // la limpieza corre en la organización de cada curso (PR 2)
    CURSOS_DEL_DOCENTE.add(course);
    String key = createKey(teacher);
    UUID tutorModel = UUID.fromString(register(teacher, key, PERSONAL_TUTOR));
    UUID moderatorModel = UUID.fromString(register(teacher, key, PERSONAL_GENERATOR));
    jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
        + " values (?,'tutor',?),(?,'moderator',?)", course, tutorModel, course, moderatorModel);

    assertThat(cleanup.clean()).isEqualTo(2);
    assertThat(cleanup.clean()).isZero();

    assertThat(jdbc.queryForObject("select count(*) from llm.course_function_model_config where course_cohort_id=?",
        Integer.class, course)).isZero();
    assertThat(personalKeys.tutor(new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID())))
        .hasValueSatisfying(candidate -> assertThat(candidate.deployment().id()).isEqualTo(tutorModel));
    assertThat(personalKeys.generator(new AiCallAttribution(AiCallDomain.GENERATOR, course, teacher)))
        .hasValueSatisfying(candidate -> assertThat(candidate.deployment().id()).isEqualTo(moderatorModel));
  }

  private void activate(UUID teacher, UUID course, String function, String deployment) {
    jdbc.update("delete from llm.personal_key_course_activation where course_cohort_id=? and function=?"
        + " and (owner_user_id=? or function<>'generator')", course, function, teacher);
    jdbc.update("insert into llm.personal_key_course_activation(owner_user_id,course_cohort_id,function,"
        + "model_deployment_id) values (?,?,?,?::uuid)", teacher, course, function, deployment);
  }

  // El id del modelo con el que se registra el deployment, para que la API acepte el recomendado y
  // el fake lo pueda invocar después.
  private void setModelId(String deployment, String modelId) {
    jdbc.update("update llm.model_deployments set model_id=? where id=?::uuid", modelId, deployment);
  }

  // El recomendado sale de la regla del backend: si cambia, el test lo sigue y, si no hay
  // recomendado para la función, falla en vez de quedar verde con un id viejo.
  private static String recommendedModelId(ModelFunction function) {
    return RecommendedModels.recommendedFor(function).stream().findFirst()
        .orElseThrow(() -> new IllegalStateException("Sin modelo recomendado para " + function));
  }
  private String tutor(UUID course, AiCallDomain domain) {
    return AiCallScope.with(new AiCallAttribution(domain, course, UUID.randomUUID()),
        () -> models.invoke(ModelFunction.TUTOR, "synthetic", "synthetic", Duration.ofSeconds(3))).model();
  }

  private String generate(UUID course, UUID teacher) {
    var generator = new GatewayQuestionModel(configs, deployments, adapter, executor).withPersonalKeys(personalKeys);
    return AiCallScope.with(new AiCallAttribution(AiCallDomain.GENERATOR, course, teacher),
        () -> generator.ask("synthetic", "synthetic")).model();
  }

  private String createKey(UUID teacher) throws Exception {
    String key = call(teacher, "PROFESSOR", post("/api/llm/me/provider-credentials")
        .content("{\"provider_key\":\"fake\",\"display_name\":\"Synthetic " + teacher
            + "\",\"configuration\":{},\"secrets\":{}}"), 200).path("id").asText();
    call(teacher, "PROFESSOR", post("/api/llm/me/provider-credentials/" + key + "/connection-test"), 200);
    return key;
  }

  private String register(UUID teacher, String key, String modelId) throws Exception {
    return call(teacher, "PROFESSOR", post("/api/llm/me/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"" + modelId + "\"}"), 200).path("id").asText();
  }

  private static String model(String deployment) {
    return "{\"model_deployment_id\":\"" + deployment + "\",\"accept_terms_version\":\"v2\"}";
  }

  private JsonNode call(UUID user, String role, MockHttpServletRequestBuilder request, int status) throws Exception {
    if ("ADMIN".equals(role)) {
      USUARIOS_ADMIN.add(user.toString());
    }
    var response = mvc.perform(request.header("X-Principal-Type", "user").header("X-User-Id", user)
        .header("X-User-Roles", role).contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isBlank() ? json.createObjectNode() : json.readTree(content);
  }
}
