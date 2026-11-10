package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import static org.mockito.ArgumentMatchers.any;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ParameterSourcePort;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class Par14ThresholdsRemoteTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final ParameterSourcePort source = mock(ParameterSourcePort.class);
  private final MovableClock clock = new MovableClock();
  private static final UUID ORG_A = UUID.fromString("aaaaaaaa-0000-4000-8000-00000000000a");
  private static final UUID ORG_B = UUID.fromString("bbbbbbbb-0000-4000-8000-00000000000b");
  private static final UUID COURSE_A = UUID.fromString("cccccccc-0000-4000-8000-00000000000a");
  private static final UUID COURSE_B = UUID.fromString("cccccccc-0000-4000-8000-00000000000b");
  private final CourseOrganizationQueryPort owners = mock(CourseOrganizationQueryPort.class);
  private final ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext scope =
      new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext();
  private final Par14Thresholds par14 = new Par14Thresholds(source, owners, scope, clock);

  Par14ThresholdsRemoteTest() {
    when(owners.find(COURSE_A)).thenReturn(Optional.of(ORG_A));
    when(owners.find(COURSE_B)).thenReturn(Optional.of(ORG_B));
  }

  private JsonNode json(String text) throws Exception {
    return mapper.readTree(text);
  }

  private static void assertUnavailable(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
    assertThatThrownBy(action)
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code()).isEqualTo("SERVICE_UNAVAILABLE"));
  }

  @Test
  void theFirstUseReadsBackofficeAndLaterUsesWithinTenMinutesReuseIt() throws Exception {
    when(source.read(ORG_A, "PAR-14")).thenReturn(Optional.of(json("{\"average\":3,\"dimension\":7}")));

    assertThat(par14.current(COURSE_A)).isEqualTo(new Thresholds(new BigDecimal("3"), 7));
    clock.advance(Duration.ofMinutes(9));
    par14.current(COURSE_A);

    verify(source, times(1)).read(ORG_A, "PAR-14");
  }

  @Test
  void afterTenMinutesItReadsAgainAndTakesTheNewValue() throws Exception {
    when(source.read(ORG_A, "PAR-14")).thenReturn(Optional.of(json("{\"average\":3,\"dimension\":7}")));
    par14.current(COURSE_A);
    when(source.read(ORG_A, "PAR-14")).thenReturn(Optional.of(json("{\"average\":4,\"dimension\":8}")));
    clock.advance(Duration.ofMinutes(10));

    assertThat(par14.current(COURSE_A).dimension()).isEqualTo(8);
    verify(source, times(2)).read(ORG_A, "PAR-14");
  }

  @Test
  void anExpiredValueIsNotUsedWhenBackofficeCannotRefreshIt() throws Exception {
    when(source.read(ORG_A, "PAR-14"))
        .thenReturn(Optional.of(json("{\"average\":3,\"dimension\":7}")));
    assertThat(par14.current(COURSE_A).dimension()).isEqualTo(7);
    clock.advance(Duration.ofMinutes(10));
    when(source.read(ORG_A, "PAR-14")).thenThrow(new IllegalStateException("caído"));

    assertUnavailable(() -> par14.current(COURSE_A));
    assertUnavailable(() -> par14.current(COURSE_A));
    verify(source, times(2)).read(ORG_A, "PAR-14");
  }

  @Test
  void whenBackofficeFailsCalibrationFailsClosedAndRetriesAfterAMinute() throws Exception {
    when(source.read(ORG_A, "PAR-14")).thenThrow(new IllegalStateException("caído"));

    assertUnavailable(() -> par14.forRun(COURSE_A));
    assertUnavailable(() -> par14.current(COURSE_A));
    verify(source, times(1)).read(ORG_A, "PAR-14");

    doReturn(Optional.of(json("{\"average\":2,\"dimension\":6}"))).when(source).read(ORG_A, "PAR-14");
    clock.advance(Duration.ofMinutes(1));

    assertThat(par14.current(COURSE_A).dimension()).isEqualTo(6);
  }

  @Test
  void anAbsentOrInvalidValueFailsClosedAndRetriesLater() throws Exception {
    when(source.read(ORG_A, "PAR-14")).thenReturn(Optional.empty());
    assertUnavailable(() -> par14.current(COURSE_A));

    when(source.read(ORG_A, "PAR-14")).thenReturn(Optional.of(json("{\"promedio\":3}")));
    clock.advance(Duration.ofMinutes(1));
    assertUnavailable(() -> par14.current(COURSE_A));
    verify(source, times(2)).read(ORG_A, "PAR-14");
  }

  @Test
  void anInstitutionalRunReadsTheEffectiveValueOfTheOrganizationThatQueuedIt() throws Exception {
    when(source.read(ORG_A, "PAR-14")).thenReturn(Optional.of(json("{\"average\":6,\"dimension\":9}")));

    try (var ignored = scope.bindOrganization(ORG_A)) {
      assertThat(par14.forInstitutionalRun()).isEqualTo(new Thresholds(new BigDecimal("6"), 9));
    }

    verify(source).read(ORG_A, "PAR-14");
  }

  @Test
  void anInstitutionalRunWithoutOrganizationOrWithoutValueFailsClosed() {
    assertUnavailable(par14::forInstitutionalRun);
    when(source.read(ORG_A, "PAR-14")).thenReturn(Optional.empty());

    try (var ignored = scope.bindOrganization(ORG_A)) {
      assertUnavailable(par14::forInstitutionalRun);
    }
  }

  @Test
  void anEventAppliesAtOnceAndCountsAsFreshSoItDoesNotRead() throws Exception {
    par14.update(ORG_A, json("{\"average\":1,\"dimension\":2}"), 1_000L);

    assertThat(par14.current(COURSE_A).dimension()).isEqualTo(2);
    verify(source, times(0)).read(ORG_A, "PAR-14");
  }

  @Test
  void aReadingKeepsTheEventOrderSoAReplayedOldEventCannotOverwriteIt() throws Exception {
    par14.update(ORG_A, json("{\"average\":1,\"dimension\":2}"), 2_000L);
    when(source.read(ORG_A, "PAR-14")).thenReturn(Optional.of(json("{\"average\":5,\"dimension\":9}")));
    clock.advance(Duration.ofMinutes(10));
    assertThat(par14.current(COURSE_A).dimension()).isEqualTo(9);

    assertThat(par14.update(ORG_A, json("{\"average\":1,\"dimension\":3}"), 1_000L)).isFalse();
    assertThat(par14.current(COURSE_A).dimension()).isEqualTo(9);
  }

  @Test
  void anEventThatArrivesDuringTheReadingIsNotOverwrittenByIt() throws Exception {
    when(source.read(ORG_A, "PAR-14")).thenAnswer(call -> {
      par14.update(ORG_A, json("{\"average\":3,\"dimension\":7}"), 5_000L);
      return Optional.of(json("{\"average\":5,\"dimension\":10}"));
    });

    par14.current(COURSE_A);

    assertThat(par14.current(COURSE_A)).isEqualTo(new Thresholds(new BigDecimal("3"), 7));
  }

  @Test
  void eachOrganizationReadsAndKeepsItsOwnValue() throws Exception {
    when(source.read(ORG_A, "PAR-14")).thenReturn(Optional.of(json("{\"average\":3,\"dimension\":7}")));
    when(source.read(ORG_B, "PAR-14")).thenReturn(Optional.of(json("{\"average\":4,\"dimension\":8}")));

    assertThat(par14.current(COURSE_A).dimension()).isEqualTo(7);
    assertThat(par14.current(COURSE_B).dimension()).isEqualTo(8);
    verify(source, times(1)).read(ORG_A, "PAR-14");
    verify(source, times(1)).read(ORG_B, "PAR-14");
  }

  @Test
  void anEventForOneOrganizationNeverChangesAnotherOrTheDefault() throws Exception {
    when(source.read(ORG_B, "PAR-14")).thenReturn(Optional.of(json("{\"average\":4,\"dimension\":8}")));
    par14.current(COURSE_B);

    par14.update(ORG_A, json("{\"average\":1,\"dimension\":2}"), 1_000L);

    assertThat(par14.current(COURSE_A).dimension()).isEqualTo(2);
    assertThat(par14.current(COURSE_B).dimension()).isEqualTo(8);
  }

  @Test
  void anEventWithoutOrganizationMakesEveryOrganizationReadAgain() throws Exception {
    when(source.read(ORG_A, "PAR-14")).thenReturn(Optional.of(json("{\"average\":3,\"dimension\":7}")));
    when(source.read(ORG_B, "PAR-14")).thenReturn(Optional.of(json("{\"average\":4,\"dimension\":8}")));
    par14.current(COURSE_A);
    par14.current(COURSE_B);

    par14.update(null, json("{\"average\":9,\"dimension\":9}"), 2_000L);

    // A and B keep what Backoffice answers for them (their override or the new default).
    when(source.read(ORG_A, "PAR-14")).thenReturn(Optional.of(json("{\"average\":3,\"dimension\":7}")));
    when(source.read(ORG_B, "PAR-14")).thenReturn(Optional.of(json("{\"average\":9,\"dimension\":9}")));
    assertThat(par14.current(COURSE_A).dimension()).isEqualTo(7);
    assertThat(par14.current(COURSE_B).dimension()).isEqualTo(9);
    verify(source, times(2)).read(ORG_A, "PAR-14");
    verify(source, times(2)).read(ORG_B, "PAR-14");
  }

  @Test
  void aReplayedGlobalEventAndAnOrganizationEventKeepTheirOwnOrder() throws Exception {
    assertThat(par14.update(ORG_A, json("{\"average\":5,\"dimension\":5}"), 1_000L)).isTrue();
    assertThat(par14.current(COURSE_A).dimension()).isEqualTo(5);
  }

  @Test
  void aCourseWithoutAKnownOwnerNeverReadsAnOrganizationValue() throws Exception {
    UUID unknown = UUID.fromString("cccccccc-0000-4000-8000-0000000000ff");
    when(owners.find(unknown)).thenReturn(Optional.empty());

    assertUnavailable(() -> par14.current(unknown));
    verify(source, times(0)).read(any(), any());
  }

  /** Reloj que se mueve a mano. */
  private static final class MovableClock extends Clock {
    private Instant now = Instant.parse("2026-10-25T10:00:00Z");

    void advance(Duration amount) {
      now = now.plus(amount);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
