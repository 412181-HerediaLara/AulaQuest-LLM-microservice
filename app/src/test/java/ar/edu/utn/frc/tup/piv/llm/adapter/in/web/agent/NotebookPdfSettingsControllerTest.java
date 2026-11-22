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
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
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
    var written = controller.updateCourse(COURSE, new NotebookPdfSettingsController.CourseRequest(false, 6, 8));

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
}
