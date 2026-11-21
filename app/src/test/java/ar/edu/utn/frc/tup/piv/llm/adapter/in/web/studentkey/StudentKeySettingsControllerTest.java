package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyProvidersService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyProvidersService.ProviderState;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeySettingsService.State;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class StudentKeySettingsControllerTest {
  private static final String BASE = "/api/llm/admin/student-keys";
  private static final UUID ADMIN = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();

  private StudentKeySettingsService settings;
  private StudentKeyProvidersService providers;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    settings = mock(StudentKeySettingsService.class);
    providers = mock(StudentKeyProvidersService.class);
    var organizations = mock(OrganizationScopeContext.class);
    when(organizations.requireOrganizationId()).thenReturn(ORG);
    var controller = new StudentKeySettingsController(settings, providers, organizations);
    mvc = MockMvcBuilders.standaloneSetup(controller)
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
    var authentication = new TestingAuthenticationToken(ADMIN.toString(), "n");
    authentication.setDetails(new GatewayCallerDetails(ADMIN.toString(), null, null, Set.of(), Set.of("ADMIN")));
    SecurityContextHolder.getContext().setAuthentication(authentication);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void getsTheSettingsWithTheEmptyShape() throws Exception {
    when(settings.current(ORG)).thenReturn(new State(false, false, null, null, null, null));

    mvc.perform(get(BASE + "/settings"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.enabled").value(false))
        .andExpect(jsonPath("$.locked").value(false))
        .andExpect(jsonPath("$.locked_reason").value(Matchers.nullValue()))
        .andExpect(jsonPath("$.disabled_reason").value(Matchers.nullValue()))
        .andExpect(jsonPath("$.updated_at").value(Matchers.nullValue()))
        .andExpect(jsonPath("$.updated_by").value(Matchers.nullValue()));
  }

  @Test
  void putsTheSettingsEnabled() throws Exception {
    Instant now = Instant.parse("2026-11-19T12:00:00Z");
    when(settings.switchTo(ORG, true, ADMIN)).thenReturn(new State(true, false, null, null, ADMIN, now));

    mvc.perform(put(BASE + "/settings").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.enabled").value(true))
        .andExpect(jsonPath("$.updated_by").value(ADMIN.toString()));
  }

  @Test
  void aSettingsBodyWithoutEnabledIs422() throws Exception {
    mvc.perform(put(BASE + "/settings").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("enabled"));
  }

  @Test
  void aSettingsBodyWithAnUnknownFieldIs400() throws Exception {
    mvc.perform(put(BASE + "/settings").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":true,\"unexpected\":1}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("unexpected"));
  }

  @Test
  void disablingLockedSettingsDoesNotChangeTeacherPermission() throws Exception {
    when(settings.switchTo(ORG, false, ADMIN)).thenReturn(new State(false, true, "CODE_AGENT_OFF", null, null, null));
    when(settings.teachersCanAdd(ORG)).thenReturn(true);

    mvc.perform(put(BASE + "/settings").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":false,\"teachers_can_add\":false}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.teachers_can_add").value(true));
    org.mockito.Mockito.verify(settings, org.mockito.Mockito.never()).setTeachersCanAdd(any(), any(Boolean.class), any());
  }
  @Test
  void lockedSettingsIsA409() throws Exception {
    when(settings.switchTo(eq(ORG), eq(true), any())).thenThrow(
        CodedException.withStatus(409, StudentKeySettingsService.LOCKED_CODE,
            "Prendé el Agente de código de la organización para usar keys de alumnos."));

    mvc.perform(put(BASE + "/settings").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value(StudentKeySettingsService.LOCKED_CODE));
  }

  @Test
  void listsTheProviders() throws Exception {
    when(providers.list()).thenReturn(List.of(new ProviderState("openai", "OpenAI", true, 4, 2)));

    mvc.perform(get(BASE + "/providers"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.providers[0].provider").value("openai"))
        .andExpect(jsonPath("$.providers[0].provider_label").value("OpenAI"))
        .andExpect(jsonPath("$.providers[0].enabled").value(true))
        .andExpect(jsonPath("$.providers[0].models_total").value(4))
        .andExpect(jsonPath("$.providers[0].models_enabled").value(2));
  }

  @Test
  void putsAProviderSwitch() throws Exception {
    when(providers.set("openai", false, ADMIN)).thenReturn(new ProviderState("openai", "OpenAI", false, 4, 2));

    mvc.perform(put(BASE + "/providers/openai").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":false}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.provider").value("openai"))
        .andExpect(jsonPath("$.enabled").value(false));
  }

  @Test
  void aProviderBodyWithoutEnabledIs422() throws Exception {
    mvc.perform(put(BASE + "/providers/openai").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("enabled"));
  }

  @Test
  void anUnknownProviderIs404() throws Exception {
    when(providers.set("nope", false, ADMIN))
        .thenThrow(new ResourceNotFoundException("El proveedor no está disponible"));

    mvc.perform(put(BASE + "/providers/nope").contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":false}"))
        .andExpect(status().isNotFound());
  }
}
