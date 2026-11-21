package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

/** El período empieza el día y la hora elegidos, en la zona de Córdoba. */
class NotebookResetTimeTest {
  private static final ZoneId CORDOBA = ZoneId.of("America/Argentina/Cordoba");

  private static ZonedDateTime at(String local) {
    return ZonedDateTime.of(java.time.LocalDateTime.parse(local), CORDOBA);
  }

  @Test
  void dailyBeforeTheHourStillBelongsToYesterday() {
    var reset = new NotebookResetTime(null, 8, 30);

    assertThat(reset.periodStart(InteractionPeriod.DAILY, at("2026-11-20T08:00")))
        .isEqualTo(at("2026-11-19T08:30"));
    assertThat(reset.periodStart(InteractionPeriod.DAILY, at("2026-11-20T08:30")))
        .isEqualTo(at("2026-11-20T08:30"));
    assertThat(reset.nextReset(InteractionPeriod.DAILY, at("2026-11-20T08:00")))
        .isEqualTo(at("2026-11-20T08:30"));
  }

  @Test
  void weeklyStartsOnTheChosenDay() {
    // 2026-11-20 es viernes; el reinicio es los miércoles a las 10:15.
    var reset = new NotebookResetTime(3, 10, 15);

    assertThat(reset.periodStart(InteractionPeriod.WEEKLY, at("2026-11-20T09:00")))
        .isEqualTo(at("2026-11-18T10:15"));
    assertThat(reset.nextReset(InteractionPeriod.WEEKLY, at("2026-11-20T09:00")))
        .isEqualTo(at("2026-11-25T10:15"));
  }

  @Test
  void weeklyOnTheSameDayBeforeTheHourBelongsToTheWeekBefore() {
    var reset = new NotebookResetTime(5, 12, 0);

    assertThat(reset.periodStart(InteractionPeriod.WEEKLY, at("2026-11-20T11:59")))
        .isEqualTo(at("2026-11-13T12:00"));
  }

  @Test
  void aDayAMonthDoesNotHaveFallsOnItsLastDay() {
    var thirtyFirst = new NotebookResetTime(31, 8, 0);

    // Abril tiene 30: el 31 cae el 30; febrero de 2027 tiene 28.
    assertThat(thirtyFirst.periodStart(InteractionPeriod.MONTHLY, at("2027-04-30T09:00")))
        .isEqualTo(at("2027-04-30T08:00"));
    assertThat(thirtyFirst.nextReset(InteractionPeriod.MONTHLY, at("2027-04-30T09:00")))
        .isEqualTo(at("2027-05-31T08:00"));
    assertThat(thirtyFirst.nextReset(InteractionPeriod.MONTHLY, at("2027-02-10T09:00")))
        .isEqualTo(at("2027-02-28T08:00"));
    assertThat(thirtyFirst.periodStart(InteractionPeriod.MONTHLY, at("2027-03-15T09:00")))
        .isEqualTo(at("2027-02-28T08:00"));
    assertThat(new NotebookResetTime(30, 0, 0).fits(InteractionPeriod.MONTHLY)).isTrue();
  }

  @Test
  void monthlyOnTheChosenDayAndOnTheLastDay() {
    var tenth = new NotebookResetTime(10, 0, 0);
    var last = new NotebookResetTime(NotebookResetTime.LAST_DAY, 23, 0);

    assertThat(tenth.periodStart(InteractionPeriod.MONTHLY, at("2026-11-05T12:00")))
        .isEqualTo(at("2026-10-10T00:00"));
    assertThat(tenth.nextReset(InteractionPeriod.MONTHLY, at("2026-11-05T12:00")))
        .isEqualTo(at("2026-11-10T00:00"));
    assertThat(last.periodStart(InteractionPeriod.MONTHLY, at("2026-11-20T12:00")))
        .isEqualTo(at("2026-10-31T23:00"));
    assertThat(last.nextReset(InteractionPeriod.MONTHLY, at("2026-11-20T12:00")))
        .isEqualTo(at("2026-11-30T23:00"));
  }

  @Test
  void midnightKeepsTheBehaviourBeforeItCouldBeChosen() {
    var now = at("2026-11-20T15:00");

    assertThat(NotebookResetTime.MIDNIGHT.periodStart(InteractionPeriod.WEEKLY, now))
        .isEqualTo(at("2026-11-16T00:00"));
    assertThat(NotebookResetTime.MIDNIGHT.periodStart(InteractionPeriod.MONTHLY, now))
        .isEqualTo(at("2026-11-01T00:00"));
    assertThat(NotebookResetTime.MIDNIGHT.nextReset(InteractionPeriod.DAILY, now))
        .isEqualTo(at("2026-11-21T00:00"));
  }

  @Test
  void aDayThatDoesNotFitTheWeekFallsBackToMonday() {
    var reset = new NotebookResetTime(20, 0, 0);

    assertThat(reset.fits(InteractionPeriod.WEEKLY)).isFalse();
    assertThat(reset.fits(InteractionPeriod.MONTHLY)).isTrue();
    assertThat(reset.fits(InteractionPeriod.DAILY)).isFalse();
    assertThat(reset.periodStart(InteractionPeriod.WEEKLY, at("2026-11-20T15:00")))
        .isEqualTo(at("2026-11-16T00:00"));
  }

  @Test
  void itRejectsAnHourMinuteOrDayOutOfRange() {
    assertThatThrownBy(() -> new NotebookResetTime(null, 24, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookResetTime(null, -1, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookResetTime(null, 0, 60)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookResetTime(null, 0, -1)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookResetTime(32, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new NotebookResetTime(-1, 0, 0)).isInstanceOf(IllegalArgumentException.class);
  }
}
