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
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** El docente fija los topes de archivos y el límite de interacciones del
 * curso dentro de los techos, uno por período; sin nada fijado rigen los
 * defaults. */
class NotebookCourseSettingsServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID TEACHER = UUID.randomUUID();
  private static final long MB = NotebookFileLimits.BYTES_PER_MB;
  private static final NotebookCoursePolicy DEFAULTS = new NotebookCoursePolicy(
      new NotebookFileLimits(20 * MB, 10), new NotebookInteractionRule(40, InteractionPeriod.DAILY));

  private final NotebookCourseSettingsPort port = mock(NotebookCourseSettingsPort.class);
  private final NotebookCourseSettingsService service = new NotebookCourseSettingsService(port,
      new NotebookCourseBounds(new NotebookSettings(true, true, 10, 20 * MB), 10, 24 * MB, 50,
          "DAILY=40,WEEKLY=200,MONTHLY=800", "DAILY=200, weekly=1000,MONTHLY=3000"));

  @Test
  void withoutAnythingSetTheDefaultsRule() {
    when(port.find(COURSE)).thenReturn(Optional.empty());

    var view = service.view(COURSE);

    assertThat(view.stored()).isNull();
    assertThat(view.effective()).isEqualTo(DEFAULTS);
    assertThat(view.defaults()).isEqualTo(DEFAULTS);
    assertThat(view.ceilings().files()).isEqualTo(new NotebookFileLimits(24 * MB, 50));
    assertThat(view.ceilings().interactions()).isEqualTo(Map.of(InteractionPeriod.DAILY, 200,
        InteractionPeriod.WEEKLY, 1000, InteractionPeriod.MONTHLY, 3000));
    assertThat(service.policy(COURSE)).isEqualTo(DEFAULTS);
  }

  @Test
  void whatTheTeacherSetsIsSavedAndRules() {
    var overrides = new NotebookCoursePolicy.Overrides(new NotebookFileLimits.Overrides(5 * MB, 3),
        new NotebookInteractionRule.Overrides(100, InteractionPeriod.WEEKLY));
    var stored = new Stored(overrides, TEACHER, OffsetDateTime.now());
    when(port.save(COURSE, overrides, TEACHER)).thenReturn(stored);

    var view = service.update(COURSE, new Change(5 * MB, 3, 100, InteractionPeriod.WEEKLY), TEACHER);

    assertThat(view.stored()).isSameAs(stored);
    assertThat(view.effective()).isEqualTo(new NotebookCoursePolicy(new NotebookFileLimits(5 * MB, 3),
        new NotebookInteractionRule(100, InteractionPeriod.WEEKLY)));
  }

  @Test
  void onlyThePeriodTakesTheDefaultLimitOfThatPeriod() {
    when(port.save(any(), any(), any())).thenAnswer(call -> new Stored(call.getArgument(1), TEACHER, null));

    var view = service.update(COURSE, new Change(null, null, null, InteractionPeriod.MONTHLY), TEACHER);

    assertThat(view.effective().interactions()).isEqualTo(new NotebookInteractionRule(800, InteractionPeriod.MONTHLY));
    assertThat(view.ceilings().interactionDefaults()).containsEntry(InteractionPeriod.WEEKLY, 200);
  }

  @Test
  void eachPeriodHasItsOwnCeiling() {
    when(port.save(any(), any(), any())).thenAnswer(call -> new Stored(call.getArgument(1), TEACHER, null));

    assertThat(service.update(COURSE, new Change(24 * MB, 50, 200, null), TEACHER).effective().interactions().limit())
        .isEqualTo(200);
    assertThat(service.update(COURSE, new Change(null, null, 3000, InteractionPeriod.MONTHLY), TEACHER)
        .effective().interactions().limit()).isEqualTo(3000);
    assertRefused(new Change(null, null, 201, null), "interaction_limit");
    assertRefused(new Change(null, null, 1001, InteractionPeriod.WEEKLY), "interaction_limit");
  }

  @Test
  void aValueOverTheCeilingOrNotPositiveIsRefusedWithTheField() {
    assertRefused(new Change(24 * MB + 1, null, null, null), "max_file_mb");
    assertRefused(new Change(0L, null, null, null), "max_file_mb");
    assertRefused(new Change(null, 51, null, null), "max_files");
    assertRefused(new Change(null, 0, null, null), "max_files");
    assertRefused(new Change(null, null, 0, null), "interaction_limit");
    verify(port, never()).save(any(), any(), any());
  }

  @Test
  void aCeilingIsRequiredForEveryPeriod() {
    var defaults = DEFAULTS;
    var files = new NotebookFileLimits(1, 1);
    assertThatThrownBy(() -> new NotebookCourseBounds(defaults, files, Map.of(InteractionPeriod.DAILY, 1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookCourseBounds(new NotebookSettings(true, true, 1, 1), 1, 1, 1, "DAILY=1,WEEKLY=1,MONTHLY=1", "DAILY"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void resettingDeletesWhatWasSetAndShowsTheDefaults() {
    var view = service.reset(COURSE);

    verify(port).delete(COURSE);
    assertThat(view.stored()).isNull();
    assertThat(view.effective()).isEqualTo(DEFAULTS);
  }

  private void assertRefused(Change change, String field) {
    assertThatThrownBy(() -> service.update(COURSE, change, TEACHER))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("VALIDATION_ERROR");
          assertThat(e.errors()).anySatisfy(error -> assertThat(error).containsValue(field));
        });
  }
}
