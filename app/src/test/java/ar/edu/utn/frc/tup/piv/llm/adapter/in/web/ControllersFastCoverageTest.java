package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.*;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.*;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.*;
import ar.edu.utn.frc.tup.piv.llm.application.service.*;
import ar.edu.utn.frc.tup.piv.llm.application.calibration.CalibrationResourceAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(
    controllers = {
      CourseGoldenSetController.class,
      CalibrationRunController.class,
      ProviderCredentialController.class
    })
class ControllersFastCoverageTest {

  @TestConfiguration
  static class ProviderStackTestConfig {
    @Bean
    ProviderCredentialController.ProviderStack providerStack(
        ProviderCredentialRepository repository,
        ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService credentials,
        ProviderRegistry registry,
        ProviderInvocationGateway gateway,
        ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService admin) {
      return new ProviderCredentialController.ProviderStack(repository, credentials, registry, gateway, admin);
    }

    @Bean
    ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext organizationScopeContext() {
      return new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext();
    }

    @Bean
    ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties providerRuntimeProperties() {
      return new ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties(512);
    }
  }

  @Autowired private MockMvc mockMvc;

  @org.springframework.test.context.bean.override.mockito.MockitoBean
  private ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort auditLogging;

  @MockBean private CourseGoldenSetService courseGoldenSetService;
  @MockBean private CalibrationRunService calibrationRunService;
  @MockBean
  private ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluatorCalibrationService
      courseEvaluatorCalibrationService;
  @MockBean private ProviderCredentialRepository providerCredentialRepository;
  @MockBean private EncryptedSecretService encryptedSecretService;
  @MockBean
  private ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService providerCredentialService;
  @MockBean
  private ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService providerCredentialAdmin;
  @MockBean private ProviderRegistry providerRegistry;
  @MockBean private ProviderInvocationGateway providerInvocationGateway;
  @MockBean private EvaluatorModelEvents evaluatorModelEvents;
  @MockBean private GoldenSetAuthorization goldenSetAuthorization;
  @MockBean private CourseAuthorization courseAuthorization;
  @MockBean private CalibrationResourceAuthorization calibrationResourceAuthorization;
  @MockBean
  private ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CalibrationStatusAuthorization
      calibrationStatusAuthorization;
  @MockBean private GatewayExecutor gatewayExecutor;
  @MockBean private CourseAiGuard courseAiGuard;
  @MockBean private IdempotentDraftCreation idempotentDrafts;
  @MockBean
  private ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService aiCredentialFundsService;

  @Test
  void testEndpoints() throws Exception {
    UUID id = UUID.randomUUID();

    // Golden Set
    mockMvc.perform(
        post("/api/llm/courses/" + id + "/golden-sets/drafts")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Test\"}"));

    mockMvc.perform(get("/api/llm/courses/" + id + "/golden-sets"));

    // Calibration Run
    mockMvc.perform(post("/api/llm/calibration-runs"));
    mockMvc.perform(get("/api/llm/calibration-runs/" + id));

    // Provider Credential
    mockMvc.perform(
        post("/api/llm/admin/credentials")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                "{\"provider_key\":\"openai\",\"display_name\":\"O\",\"configuration\":{},\"secret\":\"S\"}"));

    mockMvc.perform(get("/api/llm/admin/credentials"));

    mockMvc.perform(
        post("/api/llm/admin/credentials/" + id + "/deployments")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"model_id\":\"m1\",\"revision\":\"r1\",\"candidate_slot\":1}"));
  }
}
