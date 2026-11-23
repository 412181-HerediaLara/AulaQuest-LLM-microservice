package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfSettingsPort.Course;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfSettingsPort.Platform;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService.CourseKey;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfSettingsService;
import ar.edu.utn.frc.tup.piv.llm.configuration.GatewayCallerDetails;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import com.fasterxml.jackson.databind.node.IntNode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** El docente limita el PDF en su curso con cualquier key y el ADMIN para la organización. */
class NotebookPdfSettingsControllerTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();

  private final NotebookPdfSettingsService settings = mock(NotebookPdfSettingsService.class);
  private final CourseAuthorization courses = mock(CourseAuthorization.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final NotebookPdfSettingsController controller = new NotebookPdfSettingsController(settings,
      mock(GoldenSetAuthorization.class), courses, organizations);

  private static void signIn(String role) {
    var token = UsernamePasswordAuthenticationToken.authenticated(USER.toString(), null, List.of());
    token.setDetails(new GatewayCallerDetails(USER.toString(), "req-1", null, Set.of(), Set.of(role)));
    SecurityContextHolder.getContext().setAuthentication(token);
  }

  @AfterEach
  void clearSecurity() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void theTeacherReadsAndRestrictsWithTheInstitutionKey() {
    signIn("PROFESSOR");
    var teacher = CallerIdentity.ofUser(USER, "req-1", null);
    when(courses.requireCourseManager(eq(COURSE), any())).thenReturn(teacher);
    when(courses.requireCourseEditor(eq(COURSE), any())).thenReturn(teacher);
    var view = new NotebookPdfSettingsService.CourseView(new Course(false, 6, 8),
        new NotebookPdfSettingsService.Rules(false, 6), new Platform(true, 10), 10, 8, CourseKey.INSTITUTION, true);
    when(settings.view(COURSE)).thenReturn(view);
    when(settings.update(COURSE, new Course(false, 6, 8), USER)).thenReturn(view);

    var read = controller.course(COURSE);
    var written = controller.updateCourse(COURSE,
        new NotebookPdfSettingsController.CourseChange(false, 6, IntNode.valueOf(8)));

    assertThat(read.answersWith()).isEqualTo("INSTITUTION");
    assertThat(read.restrictOnly()).isTrue();
    assertThat(read.effective().pdfMaxPages()).isEqualTo(6);
    assertThat(read.organization().maxFiles()).isEqualTo(10);
    assertThat(written.stored().maxFiles()).isEqualTo(8);
  }

  @Test
  void theAdminReadsAndReplacesTheOrganizationLimits() {
    signIn("ADMIN");
    when(organizations.requireOrganizationId()).thenReturn(ORG);
    when(settings.platform(ORG)).thenReturn(new Platform(false, 10));
    when(settings.updatePlatform(ORG, new Platform(true, 8), USER)).thenReturn(new Platform(true, 8));

    assertThat(controller.platform().pdfEnabled()).isFalse();
    assertThat(controller.updatePlatform(new NotebookPdfSettingsController.PlatformView(true, 8)).pdfMaxPages())
        .isEqualTo(8);
    assertThatThrownBy(() -> controller.updatePlatform(new NotebookPdfSettingsController.PlatformView(null, 8)))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.updatePlatform(new NotebookPdfSettingsController.PlatformView(true, null)))
        .isInstanceOf(CodedException.class);
    verify(settings, never()).updatePlatform(eq(ORG), eq(new Platform(true, 0)), any());
  }

  // max_files también se fija desde /settings: si no viene se conserva; si viene
  // en null vuelve a lo de la organización, como el resto de los campos.
  @Test
  void withoutMaxFilesTheStoredTopIsKeptAndWithNullItTakesTheOrganizationOne() throws Exception {
    signIn("PROFESSOR");
    var teacher = CallerIdentity.ofUser(USER, "req-1", null);
    when(courses.requireCourseEditor(eq(COURSE), any())).thenReturn(teacher);
    var view = new NotebookPdfSettingsService.CourseView(new Course(false, null, 5),
        new NotebookPdfSettingsService.Rules(false, 10), new Platform(true, 10), 10, 5, CourseKey.TEACHER, true);
    when(settings.updateKeepingFiles(COURSE, false, null, USER)).thenReturn(view);
    when(settings.update(COURSE, new Course(false, null, null), USER)).thenReturn(view);
    var json = Jackson2ObjectMapperBuilder.json().build();

    var absent = json.readValue("{\"pdf_enabled\": false}", NotebookPdfSettingsController.CourseChange.class);
    var cleared = json.readValue("{\"pdf_enabled\": false, \"max_files\": null}",
        NotebookPdfSettingsController.CourseChange.class);
    var sent = json.readValue("{\"max_files\": 7}", NotebookPdfSettingsController.CourseChange.class);

    assertThat(absent.maxFiles()).isNull();
    assertThat(cleared.maxFiles().isNull()).isTrue();
    assertThat(sent.maxFiles().intValue()).isEqualTo(7);
    assertThat(controller.updateCourse(COURSE, absent).stored().maxFiles()).isEqualTo(5);
    verify(settings).updateKeepingFiles(COURSE, false, null, USER);
    controller.updateCourse(COURSE, cleared);
    verify(settings).update(COURSE, new Course(false, null, null), USER);
    var text = json.readValue("{\"max_files\": \"diez\"}", NotebookPdfSettingsController.CourseChange.class);
    assertThatThrownBy(() -> controller.updateCourse(COURSE, text)).isInstanceOf(CodedException.class);
  }
}
