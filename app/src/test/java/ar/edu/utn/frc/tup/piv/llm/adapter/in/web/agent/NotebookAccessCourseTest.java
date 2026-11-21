package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El docente puede apagar el cuaderno en su curso aunque esté encendido. */
class NotebookAccessCourseTest {
  private static final UUID COURSE = UUID.randomUUID();

  @Test
  void aCourseThatTurnedTheNotebookOffDoesNotAnswer() {
    var enablement = mock(AgentEnablementService.class);
    var guard = mock(CourseAiGuard.class);
    var courses = mock(NotebookCourseSettingsService.class);
    when(enablement.isEnabled(COURSE)).thenReturn(true);
    when(guard.allows(COURSE)).thenReturn(true);
    var access = new NotebookAccess(mock(ActiveStudentAuthorization.class), enablement, guard,
        new NotebookSettings(true, true, 10, 1000), courses);

    when(courses.notebookOn(COURSE)).thenReturn(true);
    assertThat(access.available(COURSE)).isTrue();
    when(courses.notebookOn(COURSE)).thenReturn(false);
    assertThat(access.available(COURSE)).isFalse();
  }
}
