package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.NewModel;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.ProviderDraft;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderId;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.transaction.annotation.Propagation;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

/** Gemini y Anthropic son proveedores nativos del catálogo BYOK y un modelo se carga una sola vez. */
@Transactional
@Import(ByokNativeCatalogIT.GeminiRecorder.class)
class ByokNativeCatalogIT extends AbstractIntegrationIT {
  private static final List<ProviderCredentialMaterial> GEMINI_CALLS = new CopyOnWriteArrayList<>();
  private static final String STUDENT_SECRET = "gm-student-RAWSECRET-0123456789abcdef";

  /** Sin red real: el adaptador "gemini" registra la credencial con la que lo invocan y responde. */
  @TestConfiguration
  static class GeminiRecorder {
    @Bean
    static BeanPostProcessor geminiRecorder() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (!(bean instanceof AiProviderAdapter adapter) || !"gemini".equals(adapter.descriptor().key())) {
            return bean;
          }
          return Proxy.newProxyInstance(AiProviderAdapter.class.getClassLoader(),
              new Class<?>[] {AiProviderAdapter.class}, (proxy, method, args) -> {
                if ("invoke".equals(method.getName()) || "stream".equals(method.getName())) {
                  GEMINI_CALLS.add((ProviderCredentialMaterial) args[0]);
                  return new ProviderReply("Probá con un acumulador.", 10, 5, null);
                }
                return method.invoke(adapter, args);
              });
        }
      };
    }
  }

  @Autowired private GatewayBudget budget;

  private static final UUID ACTOR = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final String GROQ = "api-groq-com";

  @Autowired private ByokProviderService service;

  @BeforeEach
  void seed() {
    ownCourse(COURSE);
    ByokCatalogSeed.enableStudentKeys(jdbc, TestOrganization.ID);
    jdbc.update("update llm.student_key_settings set teachers_can_add = true where organization_id = ?",
        TestOrganization.ID);
  }

  private String adapterOf(UUID deployment) {
    return jdbc.queryForObject("select provider_key from llm.model_deployments where id = ?", String.class,
        deployment);
  }

  private void nativeIsCreatedWithItsAdapter(String known, String baseUrl, UUID course) {
    var provider = service.createProvider(TestOrganization.ID, course, new ProviderDraft(known, null, null), ACTOR);
    assertThat(provider.provider()).isEqualTo(known);
    assertThat(provider.baseUrl()).isEqualTo(baseUrl);
    assertThat(provider.knownId()).isEqualTo(known);
    var model = service.addModel(TestOrganization.ID, course, new NewModel(known, "m-1", true), ACTOR);
    assertThat(adapterOf(model.deploymentId())).isEqualTo(known);
    assertThat(model.provider()).isEqualTo(known);
  }

  @Test
  void geminiAndAnthropicCanBeLoadedInTheOrganizationWithTheirNativeAdapter() {
    nativeIsCreatedWithItsAdapter("gemini", "https://generativelanguage.googleapis.com", null);
    nativeIsCreatedWithItsAdapter("anthropic", "https://api.anthropic.com", null);
  }

  @Test
  void geminiAndAnthropicCanBeLoadedInACourseWithTheirNativeAdapter() {
    nativeIsCreatedWithItsAdapter("gemini", "https://generativelanguage.googleapis.com", COURSE);
    nativeIsCreatedWithItsAdapter("anthropic", "https://api.anthropic.com", COURSE);
  }

  @Test
  void aFreeUrlCannotProduceAReservedProviderId() {
    for (String url : new String[] {"https://generativelanguage.googleapis.com", "https://api.anthropic.com"}) {
      assertThatThrownBy(() -> service.createProvider(TestOrganization.ID, null,
          new ProviderDraft(null, "Mío", url), ACTOR)).isInstanceOf(CodedException.class)
          .extracting(error -> ((CodedException) error).httpStatus()).isEqualTo(422);
    }
  }

  private void expectConflict(UUID course, String provider, String model, String where) {
    assertThatThrownBy(() -> service.addModel(TestOrganization.ID, course, new NewModel(provider, model, true),
        ACTOR)).isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.httpStatus()).isEqualTo(409);
          assertThat(error.getMessage()).contains(where);
        });
  }

  @Test
  void aRepeatedModelIsRejectedInTheOrganizationAndInTheCourse() {
    service.createProvider(TestOrganization.ID, null, new ProviderDraft("groq", null, null), ACTOR);
    service.addModel(TestOrganization.ID, null, new NewModel(GROQ, "llama-3", true), ACTOR);
    expectConflict(null, GROQ, "llama-3", "organización");

    service.createProvider(TestOrganization.ID, null, new ProviderDraft("gemini", null, null), ACTOR);
    service.addModel(TestOrganization.ID, COURSE, new NewModel("gemini", "g-1", true), ACTOR);
    expectConflict(COURSE, "gemini", "g-1", "curso");
  }

  @Test
  void aCourseCannotRepeatAModelThatTheOrganizationAlreadyHasInThatProvider() {
    service.createProvider(TestOrganization.ID, null, new ProviderDraft("groq", null, null), ACTOR);
    service.addModel(TestOrganization.ID, null, new NewModel(GROQ, "llama-3", true), ACTOR);

    expectConflict(COURSE, GROQ, "llama-3", "organización");
    assertThat(service.addModel(TestOrganization.ID, COURSE, new NewModel(GROQ, "llama-4", true), ACTOR)
        .modelId()).isEqualTo("llama-4");
  }

  @Test
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void aStudentTurnOnACatalogGeminiModelGoesThroughTheGeminiAdapterWithTheStudentKey() throws Exception {
    UUID course = UUID.randomUUID();
    UUID student = UUID.randomUUID();
    UUID systemCredential = UUID.randomUUID();
    UUID systemDeployment = UUID.randomUUID();
    UUID studentCredential = UUID.randomUUID();
    GEMINI_CALLS.clear();
    budget.restore(List.of());
    try {
      jdbc.update("insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
          + " on conflict (course_id) do nothing", course, TestOrganization.ID);
      var system = crypto.encrypt("{\"apiKey\":\"sk-system-RAWSECRET\"}");
      jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
          + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state)"
          + " values (?,?,'openai-compatible','Sistema','{\"baseUrl\":\"http://127.0.0.1:1/v1\"}'::jsonb,?,?,"
          + "'sk-s...CRET',?,'ACTIVE')", TestOrganization.ID, systemCredential, system.value(), system.nonce(), ACTOR);
      jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,model_id,"
          + "model_version,capabilities,evaluator_state) values (?,?,'openai-compatible','1','sys-model','1',"
          + "'{}'::jsonb,'CANDIDATE')", systemDeployment, systemCredential);
      for (String function : List.of("tutor", "code_agent")) {
        jdbc.update("insert into llm.course_function_model_config(course_cohort_id,function,model_deployment_id)"
            + " values (?,?,?)", course, function, systemDeployment);
      }
      // El modelo entra por la API del catálogo: queda con provider_key nativo y marcado para el Agente de código.
      service.createProvider(TestOrganization.ID, null, new ProviderDraft("gemini", null, null), ACTOR);
      UUID deployment = service.addModel(TestOrganization.ID, null, new NewModel("gemini", "gemini-2.5-flash", true),
          ACTOR).deploymentId();
      assertThat(adapterOf(deployment)).isEqualTo("gemini");
      jdbc.update("insert into llm.course_student_key_policy(organization_id,course_cohort_id,practice_mode,"
          + "assessment_mode,updated_by,updated_at) values (?,?,'STUDENT_ONLY','SYSTEM_ONLY',?,now())",
          TestOrganization.ID, course, ACTOR);
      jdbc.update("insert into llm.course_student_key_model(organization_id,course_cohort_id,provider,function,"
          + "model_id,deployment_id,position) values (?,?,'gemini','code_agent','gemini-2.5-flash',?,0)",
          TestOrganization.ID, course, deployment);
      var encrypted = crypto.encrypt("{\"apiKey\":\"" + STUDENT_SECRET + "\"}");
      jdbc.update("insert into llm.provider_credentials(organization_id,id,provider_key,display_name,"
          + "public_configuration,encrypted_secrets,secret_nonce,secret_mask,created_by_user_id,state,scope,"
          + "owner_user_id) values (?,?,'gemini','Asistente gemini','{}'::jsonb,?,?,'gm-s...cdef',?,'ACTIVE',"
          + "'STUDENT',?)", TestOrganization.ID, studentCredential, encrypted.value(), encrypted.nonce(), student,
          student);
      jdbc.update("insert into llm.student_assistant_key(id,organization_id,student_id,provider,credential_id,"
          + "status,consent_version,consent_accepted_at,created_at,priority)"
          + " values (?,?,?,'gemini',?,'ACTIVE','byok-v1',now(),now(),1)", UUID.randomUUID(), TestOrganization.ID,
          student, studentCredential);

      Map<String, Object> context = new LinkedHashMap<>();
      context.put("attempt_id", UUID.randomUUID());
      context.put("student_id", student);
      context.put("course_id", course);
      context.put("attempt_mode", "PRACTICE");
      context.put("language", "java");
      context.put("turn_id", "turn-1");
      context.put("student_key_mode", "STUDENT_ONLY");
      String body = json.writeValueAsString(Map.of("assistance", "ASSISTED", "messages",
          List.of(Map.of("role", "user", "content", "¿Cómo sumo una lista?")), "tools", List.of(),
          "attempt_context", context));
      var response = mvc.perform(post("/api/llm/assistant/steps").header("X-Principal-Type", "service")
          .header("X-Service-Id", "practical-challenge-service")
          .header("X-Service-Scopes", "MS,llm.assistant.step").header("Idempotency-Key", UUID.randomUUID().toString())
          .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON)
          .content(body)).andReturn().getResponse();
      assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
      JsonNode answer = json.readTree(response.getContentAsString());

      assertThat(answer.get("model").asText()).isEqualTo("gemini-2.5-flash");
      assertThat(GEMINI_CALLS).singleElement().satisfies(call -> {
        assertThat(call.providerKey()).isEqualTo("gemini");
        assertThat(call.secret("apiKey")).isEqualTo(STUDENT_SECRET);
        assertThat(call.configuration("baseUrl")).isNull();
      });
      // El host de destino es el fijo de Gemini, no uno que venga de la configuración.
      assertThat(ByokProviderId.destinationHost("gemini", null)).isEqualTo("generativelanguage.googleapis.com");
      assertThat(response.getContentAsString()).doesNotContain(STUDENT_SECRET);
    } finally {
      jdbc.update("delete from llm.assistant_turn_credential where student_id = ?", student);
      jdbc.update("delete from llm.course_student_key_policy where course_cohort_id = ?", course);
      jdbc.update("delete from llm.course_student_key_model where course_cohort_id = ?", course);
      jdbc.update("delete from llm.student_assistant_key where student_id = ?", student);
      purgeCallLog("user_id = ?", student);
      jdbc.update("delete from llm.course_function_model_config where course_cohort_id = ?", course);
      jdbc.update("delete from llm.byok_enabled_model where deployment_id in (select id from"
          + " llm.model_deployments where byok_provider_id in (select id from llm.byok_provider where provider ="
          + " 'gemini' and organization_id = ?))", TestOrganization.ID);
      jdbc.update("delete from llm.model_deployments where id = ? or byok_provider_id in (select id from"
          + " llm.byok_provider where provider = 'gemini' and organization_id = ?)", systemDeployment,
          TestOrganization.ID);
      jdbc.update("delete from llm.byok_provider where provider = 'gemini' and organization_id = ?",
          TestOrganization.ID);
      jdbc.update("delete from llm.provider_credentials where id in (?, ?)", systemCredential, studentCredential);
      jdbc.update("delete from llm.course_organizations where course_id = ?", course);
    }
  }
}
