package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseBounds;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionDefaults;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionSettingsService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** El ADMIN lee y reemplaza la configuración del cuaderno de su organización. */
class NotebookInstitutionSettingsControllerTest {
  private static final String BASE = "/api/llm/admin/notebook/settings";
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;
  private static final UUID ADMIN = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final String BODY = """
      {"notebook_enabled":true,"student_key_enabled":false,
       "questions":{"period":"WEEKLY","limit":200,"reset_day":1,"reset_hour":8,"reset_minute":30},
       "files":{"max_files":10,"max_file_mb":20,"max_links_and_notes":8},
       "teacher_limits":{"questions":{"daily":200,"weekly":1000,"monthly":3000},"max_files":50,"max_file_mb":24,"max_links_and_notes":30}}
      """;

  private NotebookInstitutionSettingsPort port;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    port = mock(NotebookInstitutionSettingsPort.class);
    when(port.customizedCourses(ORG)).thenReturn(List.of(COURSE));
    var defaults = new NotebookInstitutionDefaults(new NotebookCourseBounds(new NotebookFileLimits(20 * MB, 10),
        new NotebookFileLimits(24 * MB, 50),
        Map.of(InteractionPeriod.DAILY, 40, InteractionPeriod.WEEKLY, 200, InteractionPeriod.MONTHLY, 800),
        Map.of(InteractionPeriod.DAILY, 200, InteractionPeriod.WEEKLY, 1000, InteractionPeriod.MONTHLY, 3000)),
        false);
    var organizations = mock(OrganizationScopeContext.class);
    when(organizations.requireOrganizationId()).thenReturn(ORG);
    var controller = new NotebookInstitutionSettingsController(
        new NotebookInstitutionSettingsService(port, defaults), organizations);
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
  void withoutARowItShowsTheServiceValues() throws Exception {
    when(port.find(ORG)).thenReturn(Optional.empty());

    mvc.perform(get(BASE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.notebook_enabled").value(true))
        .andExpect(jsonPath("$.student_key_enabled").value(false))
        .andExpect(jsonPath("$.questions.period").value("DAILY"))
        .andExpect(jsonPath("$.questions.limit").value(40))
        .andExpect(jsonPath("$.questions.reset_day").value(Matchers.nullValue()))
        .andExpect(jsonPath("$.questions.reset_hour").value(0))
        .andExpect(jsonPath("$.files.max_files").value(10))
        .andExpect(jsonPath("$.files.max_file_mb").value(20))
        .andExpect(jsonPath("$.files.max_links_and_notes").value(10))
        .andExpect(jsonPath("$.teacher_limits.max_links_and_notes").value(10))
        .andExpect(jsonPath("$.technical.max_links_and_notes").value(500))
        .andExpect(jsonPath("$.price_credits").doesNotExist())
        .andExpect(jsonPath("$.teacher_limits.questions.weekly").value(1000))
        .andExpect(jsonPath("$.teacher_limits.max_file_mb").value(24))
        .andExpect(jsonPath("$.service_defaults.questions.limit").value(40))
        .andExpect(jsonPath("$.technical.max_file_mb").value(24))
        .andExpect(jsonPath("$.technical.max_price_credits").doesNotExist())
        .andExpect(jsonPath("$.customized_courses[0]").value(COURSE.toString()))
        .andExpect(jsonPath("$.updated_at").value(Matchers.nullValue()))
        .andExpect(jsonPath("$.updated_by").value(Matchers.nullValue()));
  }

  @Test
  void putReplacesEverything() throws Exception {
    var captor = ArgumentCaptor.forClass(NotebookInstitutionPolicy.class);
    when(port.save(eq(ORG), captor.capture(), eq(ADMIN), org.mockito.ArgumentMatchers.anyBoolean())).thenAnswer(call ->
        new Stored(call.getArgument(1), ADMIN, OffsetDateTime.parse("2026-11-20T12:00:00Z")));

    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.questions.period").value("WEEKLY"))
        .andExpect(jsonPath("$.questions.reset_day").value(1))
        .andExpect(jsonPath("$.questions.reset_minute").value(30))
        .andExpect(jsonPath("$.files.max_links_and_notes").value(8))
        .andExpect(jsonPath("$.teacher_limits.max_links_and_notes").value(30))
        .andExpect(jsonPath("$.updated_by").value(ADMIN.toString()));

    var saved = captor.getValue();
    assertThat(saved.defaults().files().maxLinksAndNotes()).isEqualTo(8);
    assertThat(saved.bounds().fileCeiling().maxLinksAndNotes()).isEqualTo(30);
    assertThat(saved.reset()).isEqualTo(new NotebookResetTime(1, 8, 30));
    assertThat(saved.defaults().files().maxFileBytes()).isEqualTo(20 * MB);
    assertThat(saved.bounds().fileCeiling().maxFileBytes()).isEqualTo(24 * MB);
  }

  @Test
  void aMonthlyResetOnTheLastDayAndADailyResetWithoutDay() throws Exception {
    when(port.save(eq(ORG), any(), eq(ADMIN), org.mockito.ArgumentMatchers.anyBoolean())).thenAnswer(call -> new Stored(call.getArgument(1), ADMIN, null));

    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY
            .replace("\"WEEKLY\",\"limit\":200,\"reset_day\":1", "\"MONTHLY\",\"limit\":800,\"reset_day\":0")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.questions.reset_day").value(0));
    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY
            .replace("\"WEEKLY\",\"limit\":200,\"reset_day\":1", "\"daily\",\"limit\":40,\"reset_day\":null")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.questions.period").value("DAILY"));
  }

  @Test
  void anUnknownFieldIs400() throws Exception {
    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON)
            .content(BODY.replace("\"student_key_enabled\":false", "\"student_key_enabled\":false,\"oops\":1")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("oops"));
    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON)
            .content(BODY.replace("\"student_key_enabled\":false", "\"student_key_enabled\":false,\"price_credits\":5")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("price_credits"));
    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON)
            .content(BODY.replace("\"max_files\":10", "\"max_files\":10,\"extra\":1")))
        .andExpect(status().isBadRequest());
    verify(port, never()).save(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
  }

  @ParameterizedTest
  @CsvSource(delimiter = '|', value = {
      "\"notebook_enabled\":true|\"notebook_enabled\":1|notebook_enabled",
      "\"period\":\"WEEKLY\"|\"period\":\"YEARLY\"|questions.period",
      "\"period\":\"WEEKLY\"|\"period\":3|questions.period",
      "\"limit\":200|\"limit\":0|questions.limit",
      "\"limit\":200|\"limit\":1001|questions.limit",
      "\"reset_day\":1|\"reset_day\":8|questions.reset_day",
      "\"reset_hour\":8|\"reset_hour\":24|questions.reset_hour",
      "\"reset_minute\":30|\"reset_minute\":\"30\"|questions.reset_minute",
      "\"max_file_mb\":20|\"max_file_mb\":25|files.max_file_mb",
      "\"max_file_mb\":24|\"max_file_mb\":25|teacher_limits.max_file_mb",
      "\"max_links_and_notes\":8|\"max_links_and_notes\":0|files.max_links_and_notes",
      "\"max_links_and_notes\":8|\"max_links_and_notes\":31|files.max_links_and_notes",
      "\"max_links_and_notes\":30|\"max_links_and_notes\":501|teacher_limits.max_links_and_notes",
      "\"monthly\":3000|\"monthly\":0|teacher_limits.questions.monthly",
      "\"files\":{\"max_files\":10,\"max_file_mb\":20,\"max_links_and_notes\":8}|\"files\":5|files"})
  void invalidValuesAre422WithTheField(String original, String replacement, String field) throws Exception {
    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY.replace(original, replacement)))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value(field));
    verify(port, never()).save(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
  }

  @Test
  void aMissingDayInADailyResetIsRequired() throws Exception {
    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY
            .replace("\"WEEKLY\",\"limit\":200,\"reset_day\":1,", "\"DAILY\",\"limit\":40,")))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("questions.reset_day"))
        .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_REQUIRED"));
    verify(port, never()).save(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
  }

  @Test
  void aDayInADailyResetIs422() throws Exception {
    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON)
            .content(BODY.replace("\"WEEKLY\",\"limit\":200", "\"DAILY\",\"limit\":40")))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("questions.reset_day"));
  }

  @Test
  void aBodyThatIsNotAnObjectIs422() throws Exception {
    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON).content("[]"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("body"));
  }

  @Test
  void theOwnKeyDailyCeilingIsOptionalInsideQuestions() throws Exception {
    when(port.find(ORG)).thenReturn(Optional.empty());
    mvc.perform(get(BASE)).andExpect(status().isOk())
        .andExpect(jsonPath("$.questions.student_key_daily_limit").value(300))
        .andExpect(jsonPath("$.service_defaults.questions.student_key_daily_limit").value(300));

    var captor = ArgumentCaptor.forClass(NotebookInstitutionPolicy.class);
    when(port.save(eq(ORG), captor.capture(), eq(ADMIN), org.mockito.ArgumentMatchers.anyBoolean())).thenAnswer(call ->
        new Stored(call.getArgument(1), ADMIN, OffsetDateTime.parse("2026-11-20T12:00:00Z")));
    // Sin el campo (un cliente viejo) se conserva el que rige.
    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isOk())
        .andExpect(jsonPath("$.questions.student_key_daily_limit").value(300));
    String withCeiling = BODY.replace("\"reset_minute\":30}", "\"reset_minute\":30,\"student_key_daily_limit\":1000}");
    mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON).content(withCeiling)).andExpect(status().isOk())
        .andExpect(jsonPath("$.questions.student_key_daily_limit").value(1000));
    assertThat(captor.getValue().switches().studentKeyDailyLimit()).isEqualTo(1000);

    for (String wrong : new String[] {"1001", "0", "null", "\"diez\""}) {
      String body = BODY.replace("\"reset_minute\":30}", "\"reset_minute\":30,\"student_key_daily_limit\":" + wrong + "}");
      mvc.perform(put(BASE).contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isUnprocessableEntity())
          .andExpect(jsonPath("$.errors[0].field").value("questions.student_key_daily_limit"));
    }
  }
}
