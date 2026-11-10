package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.GoldenCasesAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.application.service.platform.PlatformAiBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Si el modelo de la plataforma no responde, los casos nuevos del admin salen como 503 con RFC 7807. */
class AdminGoldenSetAuthoringControllerFailureTest {
  private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.Binding institutionalOwner;

  @org.junit.jupiter.api.BeforeEach
  void bindInstitutionalOwner() {
    institutionalOwner = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()
        .bindOrganization(TestOrganization.ID);
  }

  @org.junit.jupiter.api.AfterEach
  void unbindInstitutionalOwner() {
    institutionalOwner.close();
  }

  private static final UUID TEMPLATE = UUID.randomUUID();
  private static final String BASE = "/api/llm/admin/rubric-templates/{id}/golden-set-authoring";
  private static final CallerIdentity ACTOR = new CallerIdentity("bff", UUID.randomUUID(), null, null, true);

  private final GoldenCasesAuthoringService service = mock(GoldenCasesAuthoringService.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final PlatformAiBudget budget = mock(PlatformAiBudget.class);
  private final MockMvc mvc = MockMvcBuilders
      .standaloneSetup(new AdminGoldenSetAuthoringController(service, auth, budget))
      .setControllerAdvice(new ApiExceptionHandler())
      .addPlaceholderValue("app.api.private-path", "/api/llm")
      .build();

  AdminGoldenSetAuthoringControllerFailureTest() {
    when(auth.requireHumanAdminOrInstitutionalManager()).thenReturn(ACTOR);
  }

  private static ModelUnavailableException down() {
    return new ModelUnavailableException("secret-detail", new RuntimeException("secret-detail"));
  }

  @Test
  void aModelDownWhileBuildingThePromptPreviewIsA503() throws Exception {
    when(service.promptPreview(TestOrganization.ID, TEMPLATE, null)).thenThrow(down());

    mvc.perform(post(BASE + "/prompt-previews", TEMPLATE))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
  }

  @Test
  void aModelDownWhileQueueingAProposalIsA503() throws Exception {
    when(service.requestProposal(any(), eq(ACTOR))).thenThrow(down());

    mvc.perform(post(BASE + "/proposals", TEMPLATE)
            .contentType(MediaType.APPLICATION_JSON)
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content("{\"user_prompt\":\"p\"}"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
  }

  @Test
  void aFailureReadingAProposalIsA503() throws Exception {
    UUID proposal = UUID.randomUUID();
    when(service.findProposal(TestOrganization.ID, TEMPLATE, proposal, ACTOR)).thenThrow(down());

    mvc.perform(get(BASE + "/proposals/{p}", TEMPLATE, proposal))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
  }
}
