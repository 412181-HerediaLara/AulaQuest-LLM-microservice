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

/** Cadena persistida y dispatch real al adapter fake, nunca a proveedores pagos. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TeacherModelChainIT extends AbstractIntegrationIT {
  @Autowired private FunctionModelCandidateRepository chains;
  @Autowired private ModelInvocationService models;
  @MockitoSpyBean private FakeProviderAdapter fake;

  @Test
  void humanTeacherOwnKeyPrincipalGlobalBackupAndReorderingReachTheGateway() throws Exception {
    UUID teacher = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    CURSOS_DEL_DOCENTE.add(course);
    String path = "/api/llm/courses/" + course + "/model-assignments/tutor";
    String key = call(teacher, post("/api/llm/me/provider-credentials")
        .content("{\"provider_key\":\"fake\",\"display_name\":\"Synthetic " + teacher
            + "\",\"configuration\":{},\"secrets\":{}}"), 200).path("id").asText();
    call(teacher, post("/api/llm/me/provider-credentials/" + key + "/connection-test"), 200);
    String valid = register(teacher, key, "fake-tutor-valid");
    String invalid = register(teacher, key, "fake-tutor-invalid");
    var globalDeployment = chains.loadRuntime(ModelFunction.TUTOR).candidates().getFirst().deployment();
    String global = globalDeployment.id().toString();
    var request = assignment(valid, global, 1);
    call(teacher, put(path).content(request), 200);
    assertThat(chains.loadRuntime(ModelFunction.TUTOR, course).candidates())
        .extracting(c -> c.deployment().id().toString()).containsExactly(valid, global);
    var principal = AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID()),
        () -> models.invoke(ModelFunction.TUTOR, "synthetic", "synthetic", Duration.ofSeconds(3)));
    assertThat(principal.model()).isEqualTo("fake-tutor-valid");
    String secondKey = call(teacher, post("/api/llm/me/provider-credentials")
        .content("{\"provider_key\":\"fake\",\"display_name\":\"Synthetic second " + teacher
            + "\",\"configuration\":{},\"secrets\":{}}"), 200).path("id").asText();
    String secondOwn = register(teacher, secondKey, "fake-tutor-valid");
    call(teacher, put(path).content("{\"principal_model_deployment_id\":\"" + valid
        + "\",\"backups\":[{\"model_deployment_id\":\"" + secondOwn + "\",\"priority\":2},"
        + "{\"model_deployment_id\":\"" + global + "\",\"priority\":1}]}"), 200);
    assertThat(chains.loadRuntime(ModelFunction.TUTOR, course).candidates())
        .extracting(c -> c.deployment().id().toString()).containsExactly(valid, global, secondOwn);
    // 503 elegible simulado solo en el adapter fake: selector, credenciales y Gateway son reales.
    doThrow(new ProviderException("SYNTHETIC_PROVIDER_FAILURE", "Synthetic unavailable", null, ProviderFailure.http(503)))
        .when(fake).invoke(any(), argThat(invocation -> "fake-tutor-invalid".equals(invocation.modelId())));
    call(teacher, put(path).content(assignment(invalid, global, 1)), 200);
    var fallback = AiCallScope.with(new AiCallAttribution(AiCallDomain.TUTOR, course, UUID.randomUUID()),
        () -> models.invoke(ModelFunction.TUTOR, "synthetic", "synthetic", Duration.ofSeconds(3)));
    assertThat(fallback.text()).isNotBlank();
    assertThat(fallback.model()).isEqualTo(globalDeployment.modelId());
    verify(fake).invoke(any(), argThat(invocation -> "fake-tutor-invalid".equals(invocation.modelId())));
    call(teacher, put(path).content(assignment(global, valid, 1)), 200);
    assertThat(chains.loadRuntime(ModelFunction.TUTOR, course).candidates())
        .extracting(c -> c.deployment().id().toString()).containsExactly(global, valid);
    for (int priority : new int[]{0, -1, 3}) {
      call(teacher, put(path).content(assignment(global, valid, priority)), 400);
    }
    call(teacher, put(path).content("{\"principal_model_deployment_id\":\"" + global + "\",\"backups\":[null]}"), 400);
    // Tres credenciales distintas: ningún otro rechazo debe ocultar prioridades repetidas.
    var duplicatePriority = call(teacher, put(path).content("{\"principal_model_deployment_id\":\"" + global
        + "\",\"backups\":[{\"model_deployment_id\":\"" + valid + "\",\"priority\":1},"
        + "{\"model_deployment_id\":\"" + secondOwn + "\",\"priority\":1}]}"), 422);
    assertThat(duplicatePriority.path("detail").asText())
        .isEqualTo("Las prioridades de respaldo no pueden repetirse");
    assertThat(chains.loadRuntime(ModelFunction.TUTOR, course).candidates())
        .extracting(c -> c.deployment().id().toString()).containsExactly(global, valid);
    call(UUID.randomUUID(), put(path).content(request), 422); // No puede usar la key USER del otro docente.
    call(teacher, put("/api/llm/courses/" + UUID.randomUUID() + "/model-assignments/tutor").content(request), 403);
  }

  private String register(UUID teacher, String key, String model) throws Exception {
    return call(teacher, post("/api/llm/me/provider-credentials/" + key + "/models")
        .content("{\"model_id\":\"" + model + "\"}"), 200).path("id").asText();
  }

  private static String assignment(String principal, String backup, int priority) {
    return "{\"principal_model_deployment_id\":\"" + principal + "\",\"backups\":[{\"model_deployment_id\":\""
        + backup + "\",\"priority\":" + priority + "}]}";
  }

  private JsonNode call(UUID teacher, MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request.header("X-Principal-Type", "user").header("X-User-Id", teacher)
        .header("X-User-Roles", "PROFESSOR").contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsString());
  }
}
