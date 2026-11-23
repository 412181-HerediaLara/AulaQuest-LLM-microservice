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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookCourseSettingsService.Change;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch.Extras;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSettingsPatch.Field;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El cuaderno de cada curso: con la key de la institución rige todo lo del
 * ADMIN y el docente no cambia nada; con la suya, fija lo que quiera
 * partiendo de lo del ADMIN, sin más techo que el de subida. */
class NotebookCourseSettingsServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;
  private static final NotebookCoursePolicy DEFAULTS = new NotebookCoursePolicy(
      new NotebookFileLimits(20 * MB, 10), new NotebookInteractionRule(40, InteractionPeriod.DAILY));
  private static final NotebookCourseBounds BOUNDS = new NotebookCourseBounds(
      new NotebookSettings(true, true, 10, 20 * MB), 10, 24 * MB, 50,
      "DAILY=40,WEEKLY=200,MONTHLY=800", "DAILY=200, weekly=1000,MONTHLY=3000");

  private final NotebookCourseSettingsPort port = mock(NotebookCourseSettingsPort.class);
  private final NotebookCourseSettingsService service = NotebookCourseSettingsFixtures.service(port,
      NotebookCourseSettingsFixtures.institution(BOUNDS, true), false);
  private final NotebookCourseSettingsService teacherKey = NotebookCourseSettingsFixtures.service(port,
      NotebookCourseSettingsFixtures.institution(BOUNDS, true), true);

  @BeforeEach
  void setUp() {
    when(port.find(COURSE)).thenReturn(Optional.empty());
    when(port.save(any(), any(), any())).thenAnswer(call -> new Stored(call.getArgument(1), TEACHER, null));
  }

  @Test
  void withTheInstitutionKeyEverythingTheAdminSetsRules() {
    var view = service.view(COURSE);

    assertThat(view.stored()).isNull();
    assertThat(view.effective().policy()).isEqualTo(DEFAULTS);
    assertThat(view.effective().teacherKey()).isFalse();
    assertThat(view.effective().rules()).isEqualTo(new NotebookCourseSettingsService.Rules(
        NotebookResetTime.MIDNIGHT, true, true));
    assertThat(view.defaults()).isEqualTo(DEFAULTS);
    assertThat(view.institution()).isEqualTo(view.effective().rules());
    assertThat(view.uploadLimitBytes()).isEqualTo(NotebookCourseSettingsFixtures.UPLOAD_LIMIT);
    // El techo de links y notas del servicio es el de archivos, nunca debajo de su default.
    assertThat(view.ceilings().files()).isEqualTo(new NotebookFileLimits(24 * MB, 50, 50));
    assertThat(view.ceilings().interactions()).isEqualTo(Map.of(InteractionPeriod.DAILY, 200,
        InteractionPeriod.WEEKLY, 1000, InteractionPeriod.MONTHLY, 3000));
    assertThat(service.policy(COURSE)).isEqualTo(DEFAULTS);
    assertThat(service.notebookOn(COURSE)).isTrue();
    assertThat(service.studentKeyOn(COURSE)).isTrue();
  }

  @Test
  void withTheInstitutionKeyTheTeacherCannotChangeAnything() {
    var patch = new NotebookSettingsPatch(Field.absent(), Field.of(3), Field.absent(), Field.absent());

    assertRefused(service, new Change(5 * MB, 3, 10, InteractionPeriod.WEEKLY), "answers_with");
    assertThatThrownBy(() -> service.patch(COURSE, patch, TEACHER)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.errors()).anySatisfy(error -> assertThat(error).containsValue("answers_with")));
    verify(port, never()).save(any(), any(), any());
    verify(port, never()).lock(any());
  }

  @Test
  void withTheInstitutionKeyWhatTheTeacherStoredIsIgnored() {
    var high = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(25 * MB, 500),
        new NotebookInteractionRule.Overrides(5000, InteractionPeriod.WEEKLY),
        new NotebookCourseExtras(3, 8, 30, false, false));
    when(port.find(COURSE)).thenReturn(Optional.of(new Stored(high, TEACHER, null)));

    var effective = service.effective(COURSE);

    assertThat(effective.policy()).isEqualTo(DEFAULTS);
    assertThat(effective.rules()).isEqualTo(new NotebookCourseSettingsService.Rules(
        NotebookResetTime.MIDNIGHT, true, true));
  }

  @Test
  void withTheTeacherKeyWhatTheTeacherSetsIsSavedAndRules() {
    var overrides = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(5 * MB, 3),
        new NotebookInteractionRule.Overrides(100, InteractionPeriod.WEEKLY));
    var stored = new Stored(overrides, TEACHER, OffsetDateTime.now());
    when(port.save(COURSE, overrides, TEACHER)).thenReturn(stored);

    var view = teacherKey.update(COURSE, new Change(5 * MB, 3, 100, InteractionPeriod.WEEKLY), TEACHER);

    assertThat(view.stored()).isSameAs(stored);
    assertThat(view.effective().policy()).isEqualTo(new NotebookCoursePolicy(new NotebookFileLimits(5 * MB, 3),
        new NotebookInteractionRule(100, InteractionPeriod.WEEKLY)));
    assertThat(view.effective().rules().reset()).isEqualTo(new NotebookResetTime(1, 0, 0));
  }

  @Test
  void withTheTeacherKeyTheDayAndTimeOfTheResetAreTheCourses() {
    var extras = new NotebookCourseExtras(3, 8, 30, false, false);

    var view = teacherKey.update(COURSE, new Change(null, null, null, InteractionPeriod.WEEKLY, extras), TEACHER);

    assertThat(view.effective().rules().reset()).isEqualTo(new NotebookResetTime(3, 8, 30));
    assertThat(view.effective().rules().notebookOn()).isFalse();
    assertThat(view.effective().rules().studentKeyOn()).isFalse();
    assertThat(view.effective().policy().interactions().limit()).isEqualTo(200);
  }

  @Test
  void aResetDayNeedsThePeriodItBelongsTo() {
    assertRefused(teacherKey, new Change(null, null, null, null, extrasWithDay(3)), "reset_day");
    assertRefused(teacherKey, new Change(null, null, null, InteractionPeriod.WEEKLY, extrasWithDay(9)), "reset_day");
    assertRefused(teacherKey, new Change(null, null, null, InteractionPeriod.DAILY, extrasWithDay(2)), "reset_day");
    assertRefused(teacherKey, new Change(null, null, null, InteractionPeriod.MONTHLY, extrasWithDay(32)), "reset_day");
  }

  @Test
  void onlyThePeriodTakesTheDefaultLimitOfThatPeriod() {
    var view = teacherKey.update(COURSE, new Change(null, null, null, InteractionPeriod.MONTHLY), TEACHER);

    assertThat(view.effective().policy().interactions())
        .isEqualTo(new NotebookInteractionRule(800, InteractionPeriod.MONTHLY));
    assertThat(view.effective().rules().reset()).isEqualTo(new NotebookResetTime(1, 0, 0));
    assertThat(view.ceilings().interactionDefaults()).containsEntry(InteractionPeriod.WEEKLY, 200);
  }

  @Test
  void withTheTeacherKeyThereAreNoCeilingsButTheUploadLimit() {
    var view = teacherKey.update(COURSE, new Change(25 * MB, 500, 5000, InteractionPeriod.DAILY,
        new NotebookCourseExtras(null, 7, null, null, null)), TEACHER);

    assertThat(view.effective().teacherKey()).isTrue();
    assertThat(view.effective().policy()).isEqualTo(new NotebookCoursePolicy(new NotebookFileLimits(25 * MB, 500),
        new NotebookInteractionRule(5000, InteractionPeriod.DAILY)));
    assertThat(view.effective().rules().reset()).isEqualTo(new NotebookResetTime(null, 7, 0));
    assertRefused(teacherKey, new Change(25 * MB + 1, null, null, null), "max_file_mb");
    assertRefused(teacherKey, new Change(0L, null, null, null), "max_file_mb");
    assertRefused(teacherKey, new Change(null, 0, null, null), "max_files");
    assertRefused(teacherKey, new Change(null, null, 0, null), "interaction_limit");
  }

  @Test
  void withTheTeacherKeyAndNothingSetTheAdminValuesRule() {
    var effective = teacherKey.effective(COURSE);

    assertThat(effective.teacherKey()).isTrue();
    assertThat(effective.policy()).isEqualTo(DEFAULTS);
    assertThat(effective.rules().notebookOn()).isTrue();
  }

  @Test
  void withTheTeacherKeyTheNotebookIsTurnedOffByPatch() {
    var patch = new NotebookSettingsPatch(Field.absent(), Field.absent(), Field.absent(), Field.absent(),
        new Extras(Field.absent(), Field.absent(), Field.absent(), Field.of(false), Field.absent()));

    var view = teacherKey.patch(COURSE, patch, TEACHER);

    verify(port).lock(COURSE);
    assertThat(view.stored().overrides().extras().notebookEnabled()).isFalse();
    assertThat(view.effective().rules().notebookOn()).isFalse();
  }

  @Test
  void theStudentKeyCannotBeTurnedOnIfTheInstitutionDoesNotAllowIt() {
    var closed = NotebookCourseSettingsFixtures.service(port,
        NotebookCourseSettingsFixtures.institution(BOUNDS, false), true);
    var on = new NotebookSettingsPatch(Field.absent(), Field.absent(), Field.absent(), Field.absent(),
        new Extras(Field.absent(), Field.absent(), Field.absent(), Field.absent(), Field.of(true)));
    var off = new NotebookSettingsPatch(Field.absent(), Field.absent(), Field.absent(), Field.absent(),
        new Extras(Field.absent(), Field.absent(), Field.absent(), Field.absent(), Field.of(false)));

    assertThatThrownBy(() -> closed.patch(COURSE, on, TEACHER)).isInstanceOf(CodedException.class);
    assertThat(closed.patch(COURSE, off, TEACHER).effective().rules().studentKeyOn()).isFalse();
    assertThat(closed.studentKeyOn(COURSE)).isFalse();
  }

  @Test
  void changingThePeriodDropsTheDayOfTheOtherPeriod() {
    var weekly = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(null, null),
        new NotebookInteractionRule.Overrides(150, InteractionPeriod.WEEKLY),
        new NotebookCourseExtras(5, 10, 0, null, null));
    when(port.find(COURSE)).thenReturn(Optional.of(new Stored(weekly, TEACHER, null)));
    var patch = new NotebookSettingsPatch(Field.absent(), Field.absent(), Field.absent(),
        Field.of(InteractionPeriod.MONTHLY));

    var view = teacherKey.patch(COURSE, patch, TEACHER);

    assertThat(view.effective().rules().reset()).isEqualTo(new NotebookResetTime(1, 10, 0));
    assertThat(view.effective().policy().interactions().limit()).isEqualTo(800);
  }

  @Test
  void anExtraOutOfRangeIsRefused() {
    assertThatThrownBy(() -> new NotebookCourseExtras(null, 24, null, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookCourseExtras(null, null, 60, null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aCeilingIsRequiredForEveryPeriod() {
    var defaults = DEFAULTS;
    var files = new NotebookFileLimits(1, 1);
    assertThatThrownBy(() -> new NotebookCourseBounds(defaults, files, Map.of(InteractionPeriod.DAILY, 1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookCourseBounds(new NotebookSettings(true, true, 1, 1), 1, 1, 1,
        "DAILY=1,WEEKLY=1,MONTHLY=1", "DAILY")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void resettingDeletesWhatWasSetAndShowsTheInstitution() {
    var view = service.reset(COURSE);

    verify(port).delete(COURSE);
    assertThat(view.stored()).isNull();
    assertThat(view.effective().policy()).isEqualTo(DEFAULTS);
  }

  private static NotebookCourseExtras extrasWithDay(int day) {
    return new NotebookCourseExtras(day, null, null, null, null);
  }

  private void assertRefused(NotebookCourseSettingsService target, Change change, String field) {
    assertThatThrownBy(() -> target.update(COURSE, change, TEACHER))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("VALIDATION_ERROR");
          assertThat(e.errors()).anySatisfy(error -> assertThat(error).containsValue(field));
        });
  }

  // SDD 22 (Q11): con la key de la institución, un tope de archivos más bajo del docente rige; uno más alto no.
  @Test
  void withTheInstitutionKeyALowerFileTopOfTheTeacherRulesAndAHigherOneDoesNot() {
    var lower = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(null, 4),
        new NotebookInteractionRule.Overrides(null, null), NotebookCourseExtras.NONE);
    when(port.find(COURSE)).thenReturn(Optional.of(new Stored(lower, TEACHER, null)));
    assertThat(service.policy(COURSE).files().maxFiles()).isEqualTo(4);
    assertThat(service.courseKeyOf(COURSE)).isEqualTo(NotebookCourseSettingsService.CourseKey.INSTITUTION);
    assertThat(teacherKey.courseKeyOf(COURSE)).isEqualTo(NotebookCourseSettingsService.CourseKey.TEACHER);

    var higher = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(null, 30),
        new NotebookInteractionRule.Overrides(null, null), NotebookCourseExtras.NONE);
    when(port.find(COURSE)).thenReturn(Optional.of(new Stored(higher, TEACHER, null)));
    assertThat(service.policy(COURSE)).isEqualTo(DEFAULTS);
  }
}
