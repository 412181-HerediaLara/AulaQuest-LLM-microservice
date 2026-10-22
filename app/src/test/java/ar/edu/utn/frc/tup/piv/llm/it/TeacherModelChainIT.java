package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelCandidateRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Cadena persistida y dispatch real al adapter fake, nunca a proveedores pagos.
 * Desde el 2026-10-21 la cadena del curso la arma un ADMIN con keys del sistema
 * (globales o del curso): el docente la ve pero no la cambia, y ninguna key
 * personal entra en ella (su key se activa aparte, ver {@code PersonalKeyIT}). */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TeacherModelChainIT extends AbstractIntegrationIT {
  @Autowired private FunctionModelCandidateRepository chains;
  @Autowired private ModelInvocationService models;
  @MockitoSpyBean private FakeProviderAdapter fake;
  @Autowired private ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget budget;

  // El tope diario se reconstruye desde ai_call_log al arrancar el contexto, y todos los IT comparten la
  // base: sin esto el resultado depende del orden. El contexto se descarta al terminar la clase.
  @org.junit.jupiter.api.BeforeEach
  void roomInThePlatformCaps() {
    budget.setLimit(ModelFunction.TUTOR, new ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget.Limit(Integer.MAX_VALUE, new java.math.BigDecimal("1000000")));
  }

  @Test
  void adminCourseKeyPrincipalGlobalBackupAndReorderingReachTheGateway() throws Exception {
    UUID admin = UUID.randomUUID();
    UUID teacher = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    CURSOS_DEL_DOCENTE.add(course);
    String path = "/api/llm/courses/" + course + "/model-assignments/tutor";
    String key = courseKey(admin, course, "Synthetic " + course);
    String valid = register(admin, course, key, "fake-tutor-valid");
    String invalid = register(admin, course, key, "fake-tutor-invalid");
    var globalDeployment = chains.loadRuntime(ModelFunction.TUTOR).candidates().getFirst().deployment();
    String global = globalDeployment.id().toString();
    var request = assignment(valid, global, 1);
    call(teacher, "PROFESSOR", put(path).content(request), 403);
    call(admin, "ADMIN", put(path).content(request), 200);
    assertThat(chains.loadRuntime(ModelFunction.TUTOR, course).candidates())
        .extracting(c -> c.deployment().id().toString()).containsExactly(valid, global);
    var principal = AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID()),
        () -> models.invoke(ModelFunction.TUTOR, "synthetic", "synthetic", Duration.ofSeconds(3)));
    assertThat(principal.model()).isEqualTo("fake-tutor-valid");
    String secondKey = courseKey(admin, course, "Synthetic second " + course);
    String secondOwn = register(admin, course, secondKey, "fake-tutor-valid");
    call(admin, "ADMIN", put(path).content("{\"principal_model_deployment_id\":\"" + valid
        + "\",\"backups\":[{\"model_deployment_id\":\"" + secondOwn + "\",\"priority\":2},"
        + "{\"model_deployment_id\":\"" + global + "\",\"priority\":1}]}"), 200);
    assertThat(chains.loadRuntime(ModelFunction.TUTOR, course).candidates())
        .extracting(c -> c.deployment().id().toString()).containsExactly(valid, global, secondOwn);
    // 503 elegible simulado solo en el adapter fake: selector, credenciales y Gateway son reales.
    doThrow(new ProviderException("SYNTHETIC_PROVIDER_FAILURE", "Synthetic unavailable", null, ProviderFailure.http(503)))
        .when(fake).invoke(any(), argThat(invocation -> "fake-tutor-invalid".equals(invocation.modelId())));
    call(admin, "ADMIN", put(path).content(assignment(invalid, global, 1)), 200);
    var fallback = AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID()),
        () -> models.invoke(ModelFunction.TUTOR, "synthetic", "synthetic", Duration.ofSeconds(3)));
    assertThat(fallback.text()).isNotBlank();
    assertThat(fallback.model()).isEqualTo(globalDeployment.modelId());
    verify(fake).invoke(any(), argThat(invocation -> "fake-tutor-invalid".equals(invocation.modelId())));
    call(admin, "ADMIN", put(path).content(assignment(global, valid, 1)), 200);
    assertThat(chains.loadRuntime(ModelFunction.TUTOR, course).candidates())
        .extracting(c -> c.deployment().id().toString()).containsExactly(global, valid);
    for (int priority : new int[]{0, -1, 3}) {
      call(admin, "ADMIN", put(path).content(assignment(global, valid, priority)), 400);
    }
    call(admin, "ADMIN", put(path).content("{\"principal_model_deployment_id\":\"" + global
        + "\",\"backups\":[null]}"), 400);
    // Tres credenciales distintas: ningún otro rechazo debe ocultar prioridades repetidas.
    var duplicatePriority = call(admin, "ADMIN", put(path).content("{\"principal_model_deployment_id\":\"" + global
        + "\",\"backups\":[{\"model_deployment_id\":\"" + valid + "\",\"priority\":1},"
        + "{\"model_deployment_id\":\"" + secondOwn + "\",\"priority\":1}]}"), 422);
    assertThat(duplicatePriority.path("detail").asText())
        .isEqualTo("Las prioridades de respaldo no pueden repetirse");
    assertThat(chains.loadRuntime(ModelFunction.TUTOR, course).candidates())
        .extracting(c -> c.deployment().id().toString()).containsExactly(global, valid);
    // La key personal de un docente no entra en la cadena del curso, ni siquiera de la mano de un ADMIN.
    String personal = call(teacher, "PROFESSOR", post("/api/llm/me/provider-credentials")
        .content("{\"provider_key\":\"fake\",\"display_name\":\"Synthetic " + teacher
            + "\",\"configuration\":{},\"secrets\":{}}"), 200).path("id").asText();
    call(teacher, "PROFESSOR", post("/api/llm/me/provider-credentials/" + personal + "/connection-test"), 200);
    String personalModel = call(teacher, "PROFESSOR", post("/api/llm/me/provider-credentials/" + personal + "/models")
        .content("{\"model_id\":\"fake-tutor-valid\"}"), 200).path("id").asText();
    call(admin, "ADMIN", put(path).content(assignment(personalModel, global, 1)), 422);
    call(admin, "ADMIN", put(path).content(assignment(global, personalModel, 1)), 422);
    call(teacher, "PROFESSOR", put("/api/llm/courses/" + UUID.randomUUID() + "/model-assignments/tutor")
        .content(request), 403);
  }

  private String courseKey(UUID admin, UUID course, String name) throws Exception {
    String key = call(admin, "ADMIN", post("/api/llm/courses/" + course + "/provider-credentials")
        .content("{\"provider_key\":\"fake\",\"display_name\":\"" + name
            + "\",\"configuration\":{},\"secrets\":{}}"), 200).path("id").asText();
    call(admin, "ADMIN", post("/api/llm/courses/" + course + "/provider-credentials/" + key + "/connection-test"), 200);
    return key;
  }

  private String register(UUID admin, UUID course, String key, String model) throws Exception {
    return call(admin, "ADMIN", post("/api/llm/courses/" + course + "/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"" + model + "\"}"), 200).path("id").asText();
  }

  private static String assignment(String principal, String backup, int priority) {
    return "{\"principal_model_deployment_id\":\"" + principal + "\",\"backups\":[{\"model_deployment_id\":\""
        + backup + "\",\"priority\":" + priority + "}]}";
  }

  private JsonNode call(UUID user, String role, MockHttpServletRequestBuilder request, int status) throws Exception {
    if ("ADMIN".equals(role)) {
      USUARIOS_ADMIN.add(user.toString());
    }
    var response = mvc.perform(request.header("X-Principal-Type", "user").header("X-User-Id", user)
        .header("X-User-Roles", role).contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsString());
  }
}
