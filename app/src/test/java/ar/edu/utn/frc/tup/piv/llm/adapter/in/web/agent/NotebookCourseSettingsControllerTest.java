package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseBounds;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy.Overrides;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** El docente ve y cambia lo que fija del cuaderno de su curso: en MB, con los
 * defaults y los techos por período a la vista; un campo omitido se conserva
 * y uno en null vuelve al default. */
class NotebookCourseSettingsControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;
  private static final String URL = "/api/llm/courses/" + COURSE + "/agent/notebook/settings";
  private static final Overrides WEEKLY_100_AND_5_MB = new Overrides(new NotebookFileLimits.Overrides(5 * MB, null),
      new NotebookInteractionRule.Overrides(100, InteractionPeriod.WEEKLY));

  private final NotebookCourseSettingsPort port = mock(NotebookCourseSettingsPort.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private MockMvc mvc;

  // Con la key del docente: es la única con la que el docente cambia algo.
  @BeforeEach
  void setUp() {
    mvc = mvcAnswering(true);
    var teacher = CallerIdentity.ofUser(TEACHER, "req-1", null);
    when(courses.requireCourseManager(eq(COURSE), any())).thenReturn(teacher);
    when(courses.requireCourseEditor(eq(COURSE), any())).thenReturn(teacher);
    when(port.find(COURSE)).thenReturn(Optional.empty());
    when(port.save(eq(COURSE), any(), eq(TEACHER)))
        .thenAnswer(call -> new Stored(call.getArgument(1), TEACHER, OffsetDateTime.now()));
    var token = UsernamePasswordAuthenticationToken.authenticated(TEACHER.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(TEACHER.toString(), "req-1", null, Set.of(), Set.of("PROFESSOR")));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @AfterEach
  void clearSecurity() {
    SecurityContextHolder.clearContext();
  }

  private MockMvc mvcAnswering(boolean teacherKey) {
    var bounds = new NotebookCourseBounds(
        new NotebookCoursePolicy(new NotebookFileLimits(20 * MB, 10), new NotebookInteractionRule(40, InteractionPeriod.DAILY)),
        new NotebookFileLimits(24 * MB, 50),
        Map.of(InteractionPeriod.DAILY, 200, InteractionPeriod.WEEKLY, 1000, InteractionPeriod.MONTHLY, 3000));
    var service = ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsFixtures.service(port,
        ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsFixtures.institution(bounds, false),
        teacherKey);
    return MockMvcBuilders.standaloneSetup(
            new NotebookCourseSettingsController(service, mock(GoldenSetAuthorization.class), courses))
        .setControllerAdvice(new ApiExceptionHandler())
        .addPlaceholderValue("app.api.private-path", "/api/llm")
        .build();
  }

  private org.springframework.test.web.servlet.ResultActions putJson(String body) throws Exception {
    return mvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content(body));
  }

  @Test
  void withNothingSetTheTeacherSeesNullsTheDefaultsAndTheCeilingsPerPeriod() throws Exception {
    mvc.perform(get(URL)).andExpect(status().isOk())
        .andExpect(jsonPath("$.max_file_mb").isEmpty())
        .andExpect(jsonPath("$.max_files").isEmpty())
        .andExpect(jsonPath("$.interaction_limit").isEmpty())
        .andExpect(jsonPath("$.effective.max_file_mb").value(20))
        .andExpect(jsonPath("$.effective.max_files").value(10))
        .andExpect(jsonPath("$.effective.interaction_limit").value(40))
        .andExpect(jsonPath("$.effective.interaction_period").value("DAILY"))
        .andExpect(jsonPath("$.defaults.max_files").value(10))
        .andExpect(jsonPath("$.ceilings.max_file_mb").value(24))
        .andExpect(jsonPath("$.ceilings.max_files").value(50))
        .andExpect(jsonPath("$.ceilings.interaction_limit").value(200))
        .andExpect(jsonPath("$.ceilings.interaction_limits.WEEKLY").value(1000))
        .andExpect(jsonPath("$.ceilings.interaction_limits.MONTHLY").value(3000))
        .andExpect(jsonPath("$.max_links_and_notes").isEmpty())
        .andExpect(jsonPath("$.effective.max_links_and_notes").value(10))
        .andExpect(jsonPath("$.defaults.max_links_and_notes").value(10))
        .andExpect(jsonPath("$.ceilings.max_links_and_notes").value(10))
        .andExpect(jsonPath("$.updated_at").isEmpty());
  }

  @Test
  void withTheTeacherKeyTheLinksAndNotesTopIsTheCoursesAndHasNoCeiling() throws Exception {
    putJson("{\"max_links_and_notes\":25}").andExpect(status().isOk())
        .andExpect(jsonPath("$.max_links_and_notes").value(25))
        .andExpect(jsonPath("$.effective.max_links_and_notes").value(25))
        .andExpect(jsonPath("$.effective.max_files").value(10));
    verify(port).save(COURSE, new Overrides(new NotebookFileLimits.Overrides(null, null, 25),
        new NotebookInteractionRule.Overrides(null, null)), TEACHER);

    putJson("{\"max_links_and_notes\":0}").andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("max_links_and_notes"));
  }

  @Test
  void theTeacherSetsTheTopsInMegabytesAndTheInteractionsWithTheirPeriod() throws Exception {
    putJson("{\"max_file_mb\":5,\"interaction_limit\":100,\"interaction_period\":\"weekly\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.max_file_mb").value(5))
        .andExpect(jsonPath("$.max_files").isEmpty())
        .andExpect(jsonPath("$.interaction_limit").value(100))
        .andExpect(jsonPath("$.interaction_period").value("WEEKLY"))
        .andExpect(jsonPath("$.effective.max_files").value(10))
        .andExpect(jsonPath("$.ceilings.interaction_limit").value(1000))
        .andExpect(jsonPath("$.updated_by").value(TEACHER.toString()));
    verify(port).save(COURSE, WEEKLY_100_AND_5_MB, TEACHER);
  }

  @Test
  void aFieldThatIsNotSentKeepsWhatWasSetAndAnExplicitNullGoesBackToTheDefault() throws Exception {
    when(port.find(COURSE)).thenReturn(Optional.of(new Stored(WEEKLY_100_AND_5_MB, TEACHER, null)));

    putJson("{\"max_files\":3}").andExpect(status().isOk())
        .andExpect(jsonPath("$.max_file_mb").value(5))
        .andExpect(jsonPath("$.interaction_limit").value(100));
    verify(port).save(COURSE, new Overrides(new NotebookFileLimits.Overrides(5 * MB, 3),
        new NotebookInteractionRule.Overrides(100, InteractionPeriod.WEEKLY)), TEACHER);

    putJson("{\"max_file_mb\":null,\"interaction_period\":null}").andExpect(status().isOk());
    verify(port).save(COURSE, new Overrides(new NotebookFileLimits.Overrides(null, null),
        new NotebookInteractionRule.Overrides(null, null)), TEACHER);
  }

  @Test
  void changingOnlyThePeriodTakesThatPeriodDefaultInsteadOfA422OnTheLimit() throws Exception {
    // 1000 por semana no entra en el techo diario (200): no se arrastra.
    when(port.find(COURSE)).thenReturn(Optional.of(new Stored(new Overrides(
        new NotebookFileLimits.Overrides(null, null), new NotebookInteractionRule.Overrides(1000, InteractionPeriod.WEEKLY)),
        TEACHER, null)));

    putJson("{\"interaction_period\":\"DAILY\"}").andExpect(status().isOk())
        .andExpect(jsonPath("$.interaction_limit").isEmpty())
        .andExpect(jsonPath("$.effective.interaction_limit").value(40))
        .andExpect(jsonPath("$.defaults.interaction_limits.DAILY").value(40));
  }

  @Test
  void aTopOverTheUploadLimitOrABadValueIsA422AndNothingIsSaved() throws Exception {
    putJson("{\"max_file_mb\":26}").andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    putJson("{\"max_files\":0}").andExpect(status().isUnprocessableEntity());
    putJson("{\"interaction_period\":\"YEARLY\"}").andExpect(status().isUnprocessableEntity());
    putJson("{\"max_files\":\"diez\"}").andExpect(status().isUnprocessableEntity());
    putJson("[1]").andExpect(status().isUnprocessableEntity());
    putJson("{\"interaction_limt\":10}").andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("interaction_limt"));
    // 2^44 + 1 MB da la vuelta a 1 MB si se multiplica sin control.
    putJson("{\"max_file_mb\":17592186044417}").andExpect(status().isUnprocessableEntity());
    verify(port, never()).save(any(), any(), any());
  }

  @Test
  void resettingGoesBackToTheDefaultsWithA204() throws Exception {
    mvc.perform(delete(URL)).andExpect(status().isNoContent());

    verify(port).lock(COURSE);
    verify(port).delete(COURSE);
  }

  @Test
  void theChangeIsMergedUnderTheLockOfTheCourse() throws Exception {
    putJson("{\"max_files\":3}").andExpect(status().isOk());

    var order = org.mockito.Mockito.inOrder(port);
    order.verify(port).lock(COURSE);
    order.verify(port).find(COURSE);
    order.verify(port).save(eq(COURSE), any(), eq(TEACHER));
  }

  @Test
  void withoutAPersonCallingItIsA401() throws Exception {
    SecurityContextHolder.clearContext();

    mvc.perform(get(URL)).andExpect(status().isUnauthorized());
    verify(courses, never()).requireCourseManager(any(), any());
  }
  @Test
  void theTeacherSeesWithWhichKeyItAnswersAndTheScheduleOfTheInstitution() throws Exception {
    mvc.perform(get(URL)).andExpect(status().isOk())
        .andExpect(jsonPath("$.answers_with").value("TEACHER"))
        .andExpect(jsonPath("$.editable").value(true))
        .andExpect(jsonPath("$.upload_limit_mb").value(25))
        .andExpect(jsonPath("$.reset_day").isEmpty())
        .andExpect(jsonPath("$.reset_hour").isEmpty())
        .andExpect(jsonPath("$.price_credits").doesNotExist())
        .andExpect(jsonPath("$.effective.reset_day").isEmpty())
        .andExpect(jsonPath("$.effective.reset_hour").value(0))
        .andExpect(jsonPath("$.effective.reset_minute").value(0))
        .andExpect(jsonPath("$.effective.notebook_enabled").value(true))
        .andExpect(jsonPath("$.effective.student_key_enabled").value(false))
        .andExpect(jsonPath("$.effective.price_credits").doesNotExist())
        .andExpect(jsonPath("$.defaults.reset_hour").value(0))
        .andExpect(jsonPath("$.defaults.student_key_enabled").value(false));
  }

  @Test
  void withTheInstitutionKeyTheTeacherOnlySeesItAndEveryPutIsA422() throws Exception {
    var institution = mvcAnswering(false);

    institution.perform(get(URL)).andExpect(status().isOk())
        .andExpect(jsonPath("$.answers_with").value("INSTITUTION"))
        .andExpect(jsonPath("$.editable").value(false))
        .andExpect(jsonPath("$.effective.interaction_limit").value(40));
    institution.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content("{\"max_files\":3}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("answers_with"));
    verify(port, never()).save(any(), any(), any());
  }

  @Test
  void theTeacherSetsTheDayAndTimeOfTheResetAndTheSwitches() throws Exception {
    putJson("{\"interaction_period\":\"MONTHLY\",\"reset_day\":0,\"reset_hour\":8,\"reset_minute\":5,"
        + "\"notebook_enabled\":false,\"student_key_enabled\":false}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reset_day").value(0))
        .andExpect(jsonPath("$.reset_hour").value(8))
        .andExpect(jsonPath("$.reset_minute").value(5))
        .andExpect(jsonPath("$.notebook_enabled").value(false))
        .andExpect(jsonPath("$.effective.reset_day").value(0))
        .andExpect(jsonPath("$.effective.reset_hour").value(8))
        .andExpect(jsonPath("$.effective.reset_minute").value(5))
        .andExpect(jsonPath("$.effective.notebook_enabled").value(false))
        .andExpect(jsonPath("$.effective.student_key_enabled").value(false));
  }

  @Test
  void aBadTimeSwitchOrUnknownFieldIsA422WithTheField() throws Exception {
    putJson("{\"reset_hour\":24}").andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("reset_hour"));
    putJson("{\"reset_minute\":60}").andExpect(status().isUnprocessableEntity());
    putJson("{\"reset_minute\":\"cinco\"}").andExpect(status().isUnprocessableEntity());
    putJson("{\"notebook_enabled\":\"yes\"}").andExpect(status().isUnprocessableEntity());
    putJson("{\"price_credits\":10}").andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("price_credits"));
    putJson("{\"student_key_enabled\":true}").andExpect(status().isUnprocessableEntity());
    putJson("{\"reset_day\":3}").andExpect(status().isUnprocessableEntity());
    verify(port, never()).save(any(), any(), any());
  }

  @Test
  void aNullTimeOrSwitchGoesBackToTheInstitution() throws Exception {
    putJson("{\"reset_hour\":null,\"notebook_enabled\":null}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reset_hour").isEmpty())
        .andExpect(jsonPath("$.notebook_enabled").isEmpty());
  }

  @Test
  void theOwnKeyDailyCeilingIsOptionalAndNeverAboveTheInstitution() throws Exception {
    mvc.perform(get(URL)).andExpect(status().isOk())
        .andExpect(jsonPath("$.student_key_daily_limit").isEmpty())
        .andExpect(jsonPath("$.effective.student_key_daily_limit").value(300))
        .andExpect(jsonPath("$.defaults.student_key_daily_limit").value(300));

    putJson("{\"student_key_daily_limit\":120}").andExpect(status().isOk())
        .andExpect(jsonPath("$.student_key_daily_limit").value(120))
        .andExpect(jsonPath("$.effective.student_key_daily_limit").value(120));

    putJson("{\"student_key_daily_limit\":301}").andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("student_key_daily_limit"))
        .andExpect(jsonPath("$.errors[0].params.max").value(300));
    putJson("{\"student_key_daily_limit\":0}").andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].field").value("student_key_daily_limit"));
    putJson("{\"student_key_daily_limit\":1001}").andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.errors[0].params.max").value(1000));
    putJson("{\"student_key_daily_limit\":\"diez\"}").andExpect(status().isUnprocessableEntity());
  }
}
