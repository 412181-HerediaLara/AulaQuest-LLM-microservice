package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort.Stored;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Las interacciones del cuaderno se cuentan por curso, alumno, período y
 * carril, en la zona del curso, y se devuelven si la respuesta falla. */
class NotebookInteractionAllowanceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final ZoneId CORDOBA = ZoneId.of("America/Argentina/Cordoba");
  /** Miércoles 18 a las 23:30 en Córdoba (02:30 UTC del jueves). */
  private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-19T02:30:00Z"), ZoneOffset.UTC);
  private static final LocalDate WEDNESDAY = LocalDate.of(2026, 11, 18);
  private static final Slot COURSE_TODAY = new Slot(COURSE, STUDENT, "DAILY", WEDNESDAY, Lane.COURSE);
  private static final Slot OWN_KEY_TODAY = new Slot(COURSE, STUDENT, "DAILY", WEDNESDAY, Lane.STUDENT_KEY);

  private final NotebookCourseSettingsPort settings = mock(NotebookCourseSettingsPort.class);
  private final InteractionUsagePort usage = mock(InteractionUsagePort.class);
  private NotebookInteractionAllowance allowance;

  @BeforeEach
  void setUp() {
    var bounds = new NotebookCourseBounds(
        new NotebookCoursePolicy(new NotebookFileLimits(10, 10), new NotebookInteractionRule(40, InteractionPeriod.DAILY)),
        new NotebookFileLimits(20, 50),
        Map.of(InteractionPeriod.DAILY, 200, InteractionPeriod.WEEKLY, 1000, InteractionPeriod.MONTHLY, 3000));
    allowance = new NotebookInteractionAllowance(new NotebookCourseSettingsService(settings, bounds), usage, CLOCK,
        new NotebookInteractionAllowance.Window(CORDOBA, 300));
    when(settings.find(COURSE)).thenReturn(Optional.empty());
  }

  @Test
  void theDayIsTheDayOfTheCourseZoneNotUtc() {
    when(usage.consume(COURSE_TODAY, 40)).thenReturn(true);

    assertThat(allowance.consume(COURSE, STUDENT, Lane.COURSE)).isEqualTo(WEDNESDAY);
  }

  @Test
  void theUsageTellsWhatIsLeftAndWhenItResets() {
    when(usage.used(COURSE_TODAY)).thenReturn(7);

    var current = allowance.usage(COURSE, STUDENT);

    assertThat(current.limit()).isEqualTo(40);
    assertThat(current.used()).isEqualTo(7);
    assertThat(current.remaining()).isEqualTo(33);
    assertThat(current.period()).isEqualTo("DAILY");
    assertThat(current.resetsAt().toInstant()).isEqualTo(Instant.parse("2026-11-19T03:00:00Z"));
  }

  @Test
  void withNoneLeftItCutsBeforeAndWhenConsumingWithTheResetTime() {
    when(usage.used(COURSE_TODAY)).thenReturn(40);
    when(usage.consume(any(), anyInt())).thenReturn(false);

    assertThatThrownBy(() -> allowance.ensureAvailable(COURSE, STUDENT, Lane.COURSE))
        .isInstanceOfSatisfying(InteractionLimitReachedException.class, e -> {
          assertThat(e.code()).isEqualTo("LLM_NOTEBOOK_INTERACTION_LIMIT_REACHED");
          assertThat(e.retryAfter()).isEqualTo(1800);
          assertThat(e.params()).containsEntry("limit", 40).containsEntry("period", "DAILY")
              .containsEntry("lane", "COURSE");
        });
    assertThatThrownBy(() -> allowance.consume(COURSE, STUDENT, Lane.COURSE))
        .isInstanceOf(InteractionLimitReachedException.class);
  }

  @Test
  void theOwnKeyLaneHasItsOwnDailyCeilingApartFromTheCourseLimit() {
    when(usage.consume(OWN_KEY_TODAY, 300)).thenReturn(true);
    when(usage.used(OWN_KEY_TODAY)).thenReturn(300);

    assertThat(allowance.consume(COURSE, STUDENT, Lane.STUDENT_KEY)).isEqualTo(WEDNESDAY);
    assertThatThrownBy(() -> allowance.ensureAvailable(COURSE, STUDENT, Lane.STUDENT_KEY))
        .isInstanceOfSatisfying(InteractionLimitReachedException.class,
            e -> assertThat(e.params()).containsEntry("limit", 300).containsEntry("lane", "STUDENT_KEY"));
    verify(usage, never()).consume(COURSE_TODAY, 40);
  }

  @Test
  void theTeacherWeeklyLimitCountsFromMonday() {
    when(settings.find(COURSE)).thenReturn(Optional.of(new Stored(new NotebookCoursePolicy.Overrides(
        new NotebookFileLimits.Overrides(null, null), new NotebookInteractionRule.Overrides(100, InteractionPeriod.WEEKLY)),
        UUID.randomUUID(), null)));
    when(usage.consume(new Slot(COURSE, STUDENT, "WEEKLY", LocalDate.of(2026, 11, 16), Lane.COURSE), 100)).thenReturn(true);

    assertThat(allowance.consume(COURSE, STUDENT, Lane.COURSE)).isEqualTo(LocalDate.of(2026, 11, 16));
    assertThat(allowance.usage(COURSE, STUDENT).resetsAt().toLocalDate()).isEqualTo(LocalDate.of(2026, 11, 23));
  }

  @Test
  void releasingGivesItBackToItsLaneOnlyWhenOneWasCharged() {
    allowance.release(COURSE, STUDENT, Lane.STUDENT_KEY, WEDNESDAY);
    allowance.release(COURSE, STUDENT, Lane.COURSE, null);

    verify(usage).release(OWN_KEY_TODAY);
    verify(usage, never()).release(COURSE_TODAY);
  }
}
