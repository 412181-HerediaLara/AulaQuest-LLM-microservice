package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

/** Las preguntas vuelven a cero el día y a la hora que fija el curso, en la
 * hora de Córdoba. */
class ResetScheduleTest {
  private static final ZoneId CORDOBA = ZoneId.of("America/Argentina/Cordoba");

  private static ZonedDateTime at(int year, int month, int day, int hour, int minute) {
    return ZonedDateTime.of(year, month, day, hour, minute, 0, 0, CORDOBA);
  }

  @Test
  void everyDayAtTheChosenTime() {
    var schedule = new ResetSchedule(InteractionPeriod.DAILY, 0, 8 * 60 + 30);

    assertThat(schedule.windowStart(at(2026, 11, 18, 9, 0))).isEqualTo(at(2026, 11, 18, 8, 30));
    assertThat(schedule.windowStart(at(2026, 11, 18, 8, 0))).isEqualTo(at(2026, 11, 17, 8, 30));
    assertThat(schedule.nextReset(at(2026, 11, 18, 8, 0))).isEqualTo(at(2026, 11, 18, 8, 30));
    assertThat(schedule.nextReset(at(2026, 11, 18, 8, 30))).isEqualTo(at(2026, 11, 19, 8, 30));
  }

  @Test
  void everyWeekOnTheChosenDay() {
    // Miércoles 18/11/2026; reinicio los viernes (5) a las 18:00.
    var schedule = new ResetSchedule(InteractionPeriod.WEEKLY, 5, 18 * 60);

    assertThat(schedule.windowStart(at(2026, 11, 18, 12, 0))).isEqualTo(at(2026, 11, 13, 18, 0));
    assertThat(schedule.nextReset(at(2026, 11, 18, 12, 0))).isEqualTo(at(2026, 11, 20, 18, 0));
    assertThat(schedule.windowStart(at(2026, 11, 20, 17, 59))).isEqualTo(at(2026, 11, 13, 18, 0));
    assertThat(schedule.windowStart(at(2026, 11, 20, 18, 0))).isEqualTo(at(2026, 11, 20, 18, 0));
  }

  @Test
  void everyMonthOnTheChosenDayOrTheLastOne() {
    var fifteenth = new ResetSchedule(InteractionPeriod.MONTHLY, 15, 0);
    var last = new ResetSchedule(InteractionPeriod.MONTHLY, ResetSchedule.LAST_DAY, 23 * 60);

    assertThat(fifteenth.windowStart(at(2026, 11, 10, 0, 0))).isEqualTo(at(2026, 10, 15, 0, 0));
    assertThat(fifteenth.nextReset(at(2026, 11, 10, 0, 0))).isEqualTo(at(2026, 11, 15, 0, 0));
    assertThat(last.windowStart(at(2027, 2, 10, 0, 0))).isEqualTo(at(2027, 1, 31, 23, 0));
    assertThat(last.nextReset(at(2027, 2, 10, 0, 0))).isEqualTo(at(2027, 2, 28, 23, 0));
    assertThat(last.nextReset(at(2027, 2, 28, 23, 0))).isEqualTo(at(2027, 3, 31, 23, 0));
  }

  @Test
  void theStandardIsMondayOrTheFirstAtMidnight() {
    assertThat(ResetSchedule.standard(InteractionPeriod.WEEKLY))
        .isEqualTo(new ResetSchedule(InteractionPeriod.WEEKLY, 1, 0));
    assertThat(ResetSchedule.standard(InteractionPeriod.MONTHLY).windowStart(at(2026, 11, 18, 0, 0)))
        .isEqualTo(at(2026, 11, 1, 0, 0));
    assertThat(ResetSchedule.standard(InteractionPeriod.DAILY).time().toString()).isEqualTo("00:00");
  }

  @Test
  void aDayOrTimeOutOfRangeIsRefused() {
    assertThatThrownBy(() -> new ResetSchedule(InteractionPeriod.WEEKLY, 8, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ResetSchedule(InteractionPeriod.MONTHLY, 29, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ResetSchedule(InteractionPeriod.DAILY, 1, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ResetSchedule(InteractionPeriod.DAILY, 0, 1440))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ResetSchedule(InteractionPeriod.DAILY, 0, -1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void whatTheCourseDoesNotSetFollowsTheInstitution() {
    var institution = new ResetSchedule(InteractionPeriod.WEEKLY, 3, 600);

    assertThat(NotebookCourseExtras.NONE.schedule(institution, InteractionPeriod.WEEKLY)).isEqualTo(institution);
    assertThat(NotebookCourseExtras.NONE.schedule(institution, InteractionPeriod.MONTHLY))
        .isEqualTo(new ResetSchedule(InteractionPeriod.MONTHLY, 1, 600));
    assertThat(new NotebookCourseExtras(6, 0, null, null, null).schedule(institution, InteractionPeriod.WEEKLY))
        .isEqualTo(new ResetSchedule(InteractionPeriod.WEEKLY, 6, 0));
    assertThat(new NotebookCourseExtras(6, null, null, null, null).schedule(institution, InteractionPeriod.DAILY))
        .isEqualTo(new ResetSchedule(InteractionPeriod.DAILY, 0, 600));
  }

  @Test
  void theCourseNeverTurnsOnWhatTheInstitutionKeepsOff() {
    var off = new NotebookCourseExtras(null, null, false, false, null);
    var on = new NotebookCourseExtras(null, null, true, true, null);

    assertThat(NotebookCourseExtras.NONE.notebookOn(true)).isTrue();
    assertThat(off.notebookOn(true)).isFalse();
    assertThat(on.notebookOn(false)).isFalse();
    assertThat(NotebookCourseExtras.NONE.studentKeyOn(true)).isTrue();
    assertThat(off.studentKeyOn(true)).isFalse();
    assertThat(on.studentKeyOn(false)).isFalse();
    assertThat(NotebookCourseExtras.NONE.priceCredits(false, 50)).isEqualTo(50);
    assertThat(NotebookCourseExtras.NONE.priceCredits(true, 50)).isZero();
    assertThat(new NotebookCourseExtras(null, null, null, null, 7).priceCredits(true, 50)).isEqualTo(7);
    assertThatThrownBy(() -> new NotebookCourseExtras(null, 1440, null, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookCourseExtras(null, null, null, null, -1))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
