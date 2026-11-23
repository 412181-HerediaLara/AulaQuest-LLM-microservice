package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfSettingsPort.Course;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfSettingsPort.Platform;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService.CourseKey;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;

class NotebookPdfSettingsServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID ORG = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();

  private final NotebookPdfSettingsPort port = mock(NotebookPdfSettingsPort.class);
  private final NotebookCourseSettingsService courses = mock(NotebookCourseSettingsService.class);
  private final NotebookCourseSettingsPort locks = mock(NotebookCourseSettingsPort.class);
  private final NotebookInstitutionPolicyPort institutions = mock(NotebookInstitutionPolicyPort.class);
  private final NotebookInstitutionSettingsPort rows = mock(NotebookInstitutionSettingsPort.class);
  private final NotebookInstitutionDefaults defaults = mock(NotebookInstitutionDefaults.class);
  private final NotebookPdfSettingsService service =
      new NotebookPdfSettingsService(port, courses, locks, new NotebookPdfInstitutions(institutions, rows, defaults),
          10, new NotebookPdfProperties(true, 100, 60_000));

  @BeforeEach
  void organization() {
    var institution = mock(NotebookInstitutionPolicy.class, Answers.RETURNS_DEEP_STUBS);
    when(institution.defaults().files().maxFiles()).thenReturn(10);
    when(institutions.forCourse(COURSE)).thenReturn(institution);
    var policy = mock(NotebookCoursePolicy.class);
    when(policy.files()).thenReturn(new NotebookFileLimits(1024, 8));
    when(courses.policy(COURSE)).thenReturn(policy);
    when(port.platformForCourse(COURSE)).thenReturn(Optional.of(new Platform(true, 10)));
    when(port.course(COURSE)).thenReturn(Course.NONE);
  }

  @Test
  void resolvesWhatRulesForEachKey() {
    assertThat(NotebookPdfSettingsService.resolve(new Platform(true, 10), Course.NONE, true))
        .isEqualTo(new NotebookPdfSettingsService.Rules(true, 10));
    assertThat(NotebookPdfSettingsService.resolve(new Platform(true, 10), new Course(false, 30, null), false))
        .isEqualTo(new NotebookPdfSettingsService.Rules(false, 30));
    assertThat(NotebookPdfSettingsService.resolve(new Platform(true, 10), new Course(true, 30, null), true))
        .isEqualTo(new NotebookPdfSettingsService.Rules(true, 10));
    assertThat(NotebookPdfSettingsService.resolve(new Platform(false, 10), new Course(true, null, null), false)
        .enabled()).isFalse();
  }

  @Test
  void showsTheCourseViewAndItsRules() {
    when(courses.courseKeyOf(COURSE)).thenReturn(CourseKey.INSTITUTION);
    when(port.course(COURSE)).thenReturn(new Course(null, 6, 8));

    var view = service.view(COURSE);

    assertThat(view.effective()).isEqualTo(new NotebookPdfSettingsService.Rules(true, 6));
    assertThat(view.organizationMaxFiles()).isEqualTo(10);
    assertThat(view.maxFiles()).isEqualTo(8);
    assertThat(view.editable()).isTrue();
    assertThat(service.rules(COURSE).maxPages()).isEqualTo(6);
  }

  @Test
  void withTheInstitutionKeyTheTeacherOnlyRestricts() {
    when(courses.courseKeyOf(COURSE)).thenReturn(CourseKey.INSTITUTION);

    service.update(COURSE, new Course(false, 6, 8), ACTOR);
    verify(port).saveCourse(COURSE, new Course(false, 6, 8), ACTOR);

    assertThatThrownBy(() -> service.update(COURSE, new Course(null, 12, null), ACTOR))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.update(COURSE, new Course(null, null, 11), ACTOR))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void withTheTeacherKeyPagesAreFreeButTheAdminSwitchStillRules() {
    when(courses.courseKeyOf(COURSE)).thenReturn(CourseKey.TEACHER);
    service.update(COURSE, new Course(true, 50, 40), ACTOR);
    verify(port).saveCourse(COURSE, new Course(true, 50, 40), ACTOR);

    when(port.platformForCourse(COURSE)).thenReturn(Optional.of(new Platform(false, 10)));
    assertThatThrownBy(() -> service.update(COURSE, new Course(true, null, null), ACTOR))
        .isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> service.update(COURSE, new Course(null, 0, null), ACTOR))
        .isInstanceOf(CodedException.class);
  }

  // Sin max_files en el pedido se conserva el tope guardado, aunque con la key de
  // la institución ya no se pudiera fijar: no se vuelve a validar lo que no cambia.
  @Test
  void changingOnlyThePdfLimitsKeepsTheStoredFileTop() {
    when(courses.courseKeyOf(COURSE)).thenReturn(CourseKey.INSTITUTION);
    when(port.course(COURSE)).thenReturn(new Course(null, null, 40));

    service.updateKeepingFiles(COURSE, false, 6, ACTOR);

    verify(port).saveCourse(COURSE, new Course(false, 6, 40), ACTOR);
    assertThatThrownBy(() -> service.updateKeepingFiles(COURSE, null, 12, ACTOR))
        .isInstanceOf(CodedException.class);
  }

  @Test
  void aCutPolicyCannotBeChanged() {
    when(courses.courseKeyOf(COURSE)).thenReturn(CourseKey.CUT);

    assertThatThrownBy(() -> service.update(COURSE, Course.NONE, ACTOR)).isInstanceOf(CodedException.class);
    assertThat(service.view(COURSE).editable()).isFalse();
    verify(port, never()).saveCourse(any(), any(), any());
  }

  @Test
  void anOrganizationWithoutSettingsHasThePdfOffAndSavingCreatesItsSettings() {
    when(port.platform(ORG)).thenReturn(Optional.empty());
    assertThat(service.platform(ORG)).isEqualTo(new Platform(false, 10));

    var fallback = mock(NotebookInstitutionPolicy.class);
    when(defaults.fallback()).thenReturn(fallback);
    when(rows.find(ORG)).thenReturn(Optional.empty());
    service.updatePlatform(ORG, new Platform(true, 8), ACTOR);
    verify(rows).save(ORG, fallback, ACTOR, false);
    verify(port).savePlatform(ORG, new Platform(true, 8), ACTOR);

    assertThatThrownBy(() -> service.updatePlatform(ORG, new Platform(true, 0), ACTOR))
        .isInstanceOf(CodedException.class);
  }

  // Ni el ADMIN ni el docente con su key pasan la guarda técnica: al crear el
  // PDF se recortaría igual y la configuración diría algo que no rige.
  @Test
  void noKeyGoesPastTheTechnicalPageGuard() {
    when(rows.find(ORG)).thenReturn(Optional.of(mock(NotebookInstitutionSettingsPort.Stored.class)));
    service.updatePlatform(ORG, new Platform(true, 100), ACTOR);
    assertThatThrownBy(() -> service.updatePlatform(ORG, new Platform(true, 101), ACTOR))
        .isInstanceOfSatisfying(CodedException.class, NotebookPdfSettingsServiceTest::pastTheGuard);

    when(courses.courseKeyOf(COURSE)).thenReturn(CourseKey.TEACHER);
    when(port.platformForCourse(COURSE)).thenReturn(Optional.of(new Platform(true, 100)));
    service.update(COURSE, new Course(null, 100, null), ACTOR);
    assertThatThrownBy(() -> service.update(COURSE, new Course(null, 101, null), ACTOR))
        .isInstanceOfSatisfying(CodedException.class, NotebookPdfSettingsServiceTest::pastTheGuard);
    assertThatThrownBy(() -> service.updateKeepingFiles(COURSE, null, 101, ACTOR))
        .isInstanceOf(CodedException.class);
    verify(port, never()).savePlatform(ORG, new Platform(true, 101), ACTOR);
  }

  private static void pastTheGuard(CodedException error) {
    assertThat(error.errors().get(0)).containsEntry("field", "pdf_max_pages")
        .containsEntry("params", Map.of("min", 1, "max", 100));
  }

  @Test
  void exposesTheServiceFlagTheTechnicalGuardAndTheLastSave() {
    var saved = new NotebookPdfSettingsPort.Saved(Instant.parse("2026-11-23T10:00:00Z"), ACTOR);
    when(port.platformSaved(ORG)).thenReturn(Optional.of(saved));

    assertThat(service.limits()).isEqualTo(new NotebookPdfSettingsService.Limits(true, 100));
    assertThat(service.switchedOffBy(COURSE)).isEqualTo("COURSE");
    when(port.platformForCourse(COURSE)).thenReturn(Optional.of(new Platform(false, 10)));
    assertThat(service.switchedOffBy(COURSE)).isEqualTo("ORGANIZATION");
    assertThat(service.platformSaved(ORG)).contains(saved);
  }

  @Test
  void aCourseWithoutOrganizationSettingsTakesTheFallback() {
    when(port.platformForCourse(COURSE)).thenReturn(Optional.empty());
    when(courses.courseKeyOf(COURSE)).thenReturn(CourseKey.TEACHER);

    assertThat(service.rules(COURSE).enabled()).isFalse();
  }
}
