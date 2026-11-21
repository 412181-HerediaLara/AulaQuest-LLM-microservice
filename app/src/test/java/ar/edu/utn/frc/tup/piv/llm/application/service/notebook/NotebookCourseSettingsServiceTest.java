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
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.ResetSchedule;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** El docente fija el cuaderno de su curso: con la key de la institución,
 * dentro de sus máximos; con la suya, sin máximos salvo el techo de subida.
 * Lo que no fija sigue a la institución. */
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
      NotebookCourseSettingsFixtures.institution(BOUNDS, true, 50), false);
  private final NotebookCourseSettingsService teacherKey = NotebookCourseSettingsFixtures.service(port,
      NotebookCourseSettingsFixtures.institution(BOUNDS, true, 50), true);

  @BeforeEach
  void setUp() {
    when(port.find(COURSE)).thenReturn(Optional.empty());
    when(port.save(any(), any(), any())).thenAnswer(call -> new Stored(call.getArgument(1), TEACHER, null));
  }

  @Test
  void withoutAnythingSetTheInstitutionRules() {
    var view = service.view(COURSE);

    assertThat(view.stored()).isNull();
    assertThat(view.effective().policy()).isEqualTo(DEFAULTS);
    assertThat(view.effective().teacherKey()).isFalse();
    assertThat(view.effective().rules()).isEqualTo(new NotebookCourseSettingsService.Rules(
        ResetSchedule.standard(InteractionPeriod.DAILY), true, true, 50));
    assertThat(view.defaults()).isEqualTo(DEFAULTS);
    assertThat(view.institution().priceCredits()).isEqualTo(50);
    assertThat(view.uploadLimitBytes()).isEqualTo(NotebookCourseSettingsFixtures.UPLOAD_LIMIT);
    assertThat(view.ceilings().files()).isEqualTo(new NotebookFileLimits(24 * MB, 50));
    assertThat(view.ceilings().interactions()).isEqualTo(Map.of(InteractionPeriod.DAILY, 200,
        InteractionPeriod.WEEKLY, 1000, InteractionPeriod.MONTHLY, 3000));
    assertThat(service.policy(COURSE)).isEqualTo(DEFAULTS);
    assertThat(service.notebookOn(COURSE)).isTrue();
    assertThat(service.studentKeyOn(COURSE)).isTrue();
  }

  @Test
  void whatTheTeacherSetsIsSavedAndRules() {
    var overrides = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(5 * MB, 3),
        new NotebookInteractionRule.Overrides(100, InteractionPeriod.WEEKLY));
    var stored = new Stored(overrides, TEACHER, OffsetDateTime.now());
    when(port.save(COURSE, overrides, TEACHER)).thenReturn(stored);

    var view = service.update(COURSE, new Change(5 * MB, 3, 100, InteractionPeriod.WEEKLY), TEACHER);

    assertThat(view.stored()).isSameAs(stored);
    assertThat(view.effective().policy()).isEqualTo(new NotebookCoursePolicy(new NotebookFileLimits(5 * MB, 3),
        new NotebookInteractionRule(100, InteractionPeriod.WEEKLY)));
    assertThat(view.effective().rules().schedule()).isEqualTo(ResetSchedule.standard(InteractionPeriod.WEEKLY));
  }

  @Test
  void theDayAndTimeOfTheResetAreTheCourses() {
    var extras = new NotebookCourseExtras(3, 8 * 60 + 30, false, false, null);

    var view = service.update(COURSE, new Change(null, null, null, InteractionPeriod.WEEKLY, extras), TEACHER);

    assertThat(view.effective().rules().schedule()).isEqualTo(new ResetSchedule(InteractionPeriod.WEEKLY, 3, 510));
    assertThat(view.effective().rules().notebookOn()).isFalse();
    assertThat(view.effective().rules().studentKeyOn()).isFalse();
    assertThat(view.effective().policy().interactions().limit()).isEqualTo(200);
  }

  @Test
  void aResetDayNeedsThePeriodItBelongsTo() {
    assertRefused(service, new Change(null, null, null, null, new NotebookCourseExtras(3, null, null, null, null)),
        "reset_day");
    assertRefused(service, new Change(null, null, null, InteractionPeriod.WEEKLY,
        new NotebookCourseExtras(9, null, null, null, null)), "reset_day");
    assertRefused(service, new Change(null, null, null, InteractionPeriod.MONTHLY,
        new NotebookCourseExtras(29, null, null, null, null)), "reset_day");
  }

  @Test
  void onlyThePeriodTakesTheDefaultLimitOfThatPeriod() {
    var view = service.update(COURSE, new Change(null, null, null, InteractionPeriod.MONTHLY), TEACHER);

    assertThat(view.effective().policy().interactions())
        .isEqualTo(new NotebookInteractionRule(800, InteractionPeriod.MONTHLY));
    assertThat(view.ceilings().interactionDefaults()).containsEntry(InteractionPeriod.WEEKLY, 200);
  }

  @Test
  void eachPeriodHasItsOwnCeilingWithTheInstitutionKey() {
    assertThat(service.update(COURSE, new Change(24 * MB, 50, 200, null), TEACHER)
        .effective().policy().interactions().limit()).isEqualTo(200);
    assertThat(service.update(COURSE, new Change(null, null, 3000, InteractionPeriod.MONTHLY), TEACHER)
        .effective().policy().interactions().limit()).isEqualTo(3000);
    assertRefused(service, new Change(null, null, 201, null), "interaction_limit");
    assertRefused(service, new Change(null, null, 1001, InteractionPeriod.WEEKLY), "interaction_limit");
  }

  @Test
  void aValueOverTheCeilingOrNotPositiveIsRefusedWithTheField() {
    assertRefused(service, new Change(24 * MB + 1, null, null, null), "max_file_mb");
    assertRefused(service, new Change(0L, null, null, null), "max_file_mb");
    assertRefused(service, new Change(null, 51, null, null), "max_files");
    assertRefused(service, new Change(null, 0, null, null), "max_files");
    assertRefused(service, new Change(null, null, 0, null), "interaction_limit");
    verify(port, never()).save(any(), any(), any());
  }

  @Test
  void withTheTeacherKeyThereAreNoCeilingsButTheUploadLimit() {
    var view = teacherKey.update(COURSE, new Change(25 * MB, 500, 5000, InteractionPeriod.DAILY,
        new NotebookCourseExtras(null, null, null, null, 10)), TEACHER);

    assertThat(view.effective().teacherKey()).isTrue();
    assertThat(view.effective().policy()).isEqualTo(new NotebookCoursePolicy(new NotebookFileLimits(25 * MB, 500),
        new NotebookInteractionRule(5000, InteractionPeriod.DAILY)));
    assertThat(view.effective().rules().priceCredits()).isEqualTo(10);
    assertRefused(teacherKey, new Change(25 * MB + 1, null, null, null), "max_file_mb");
    assertRefused(teacherKey, new Change(null, 0, null, null), "max_files");
  }

  @Test
  void withTheTeacherKeyAnUnsetPriceChargesNothing() {
    assertThat(teacherKey.effective(COURSE).rules().priceCredits()).isZero();
  }

  @Test
  void backOnTheInstitutionKeyWhatPassesTheCeilingsIsCutToThem() {
    var high = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(25 * MB, 500),
        new NotebookInteractionRule.Overrides(5000, InteractionPeriod.DAILY),
        new NotebookCourseExtras(null, null, null, null, 10));
    when(port.find(COURSE)).thenReturn(Optional.of(new Stored(high, TEACHER, null)));

    var effective = service.effective(COURSE);

    assertThat(effective.policy()).isEqualTo(new NotebookCoursePolicy(new NotebookFileLimits(24 * MB, 50),
        new NotebookInteractionRule(200, InteractionPeriod.DAILY)));
    assertThat(effective.rules().priceCredits()).isEqualTo(50);
  }

  @Test
  void thePriceIsOnlySetWithTheTeacherKey() {
    var patch = new NotebookSettingsPatch(Field.absent(), Field.absent(), Field.absent(), Field.absent(),
        new Extras(Field.absent(), Field.absent(), Field.absent(), Field.absent(), Field.of(10)));

    assertThatThrownBy(() -> service.patch(COURSE, patch, TEACHER)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.errors()).anySatisfy(error -> assertThat(error).containsValue("question_price_credits")));
    assertThat(teacherKey.patch(COURSE, patch, TEACHER).stored().overrides().extras().questionPriceCredits())
        .isEqualTo(10);
  }

  @Test
  void theStudentKeyCannotBeTurnedOnIfTheInstitutionDoesNotAllowIt() {
    var closed = NotebookCourseSettingsFixtures.service(port,
        NotebookCourseSettingsFixtures.institution(BOUNDS, false, 0), false);
    var on = new NotebookSettingsPatch(Field.absent(), Field.absent(), Field.absent(), Field.absent(),
        new Extras(Field.absent(), Field.absent(), Field.absent(), Field.of(true), Field.absent()));
    var off = new NotebookSettingsPatch(Field.absent(), Field.absent(), Field.absent(), Field.absent(),
        new Extras(Field.absent(), Field.absent(), Field.absent(), Field.of(false), Field.absent()));

    assertThatThrownBy(() -> closed.patch(COURSE, on, TEACHER)).isInstanceOf(CodedException.class);
    assertThat(closed.patch(COURSE, off, TEACHER).effective().rules().studentKeyOn()).isFalse();
    assertThat(closed.studentKeyOn(COURSE)).isFalse();
  }

  @Test
  void changingThePeriodDropsTheDayOfTheOtherPeriod() {
    var weekly = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(null, null),
        new NotebookInteractionRule.Overrides(150, InteractionPeriod.WEEKLY),
        new NotebookCourseExtras(5, 600, null, null, null));
    when(port.find(COURSE)).thenReturn(Optional.of(new Stored(weekly, TEACHER, null)));
    var patch = new NotebookSettingsPatch(Field.absent(), Field.absent(), Field.absent(),
        Field.of(InteractionPeriod.MONTHLY));

    var view = service.patch(COURSE, patch, TEACHER);

    assertThat(view.effective().rules().schedule()).isEqualTo(new ResetSchedule(InteractionPeriod.MONTHLY, 1, 600));
    assertThat(view.effective().policy().interactions().limit()).isEqualTo(800);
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

  private void assertRefused(NotebookCourseSettingsService target, Change change, String field) {
    assertThatThrownBy(() -> target.update(COURSE, change, TEACHER))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("VALIDATION_ERROR");
          assertThat(e.errors()).anySatisfy(error -> assertThat(error).containsValue(field));
        });
  }
}
