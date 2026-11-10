package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.http.CourseAiEnabledEntries.CachedValue;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Bordes de vigencia y prioridad de respuestas de Cursos para gasto y calibración. */
class CourseAiPermissionBoundaryTest {
  private static final Instant NOW = Instant.parse("2031-03-10T12:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  private static final OffsetDateTime REQUESTED = NOW.atOffset(ZoneOffset.UTC);

  @ParameterizedTest
  @ValueSource(longs = {-1000000, -1, 0})
  void anAiPermissionExpiresAtItsExactDeadline(long offsetNanos) {
    var entry = value(true, "PASSED", null, NOW.plusNanos(offsetNanos), NOW.plusSeconds(60), false, false);

    assertThat(CourseAiEnabledEntries.isAiEnabledFresh(entry, CLOCK)).isFalse();
    assertThat(CourseAiEnabledEntries.isCalibrationFresh(entry, CLOCK)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(longs = {1, 1000000, 1000000000})
  void anAiPermissionRemainsFreshStrictlyBeforeItsDeadline(long offsetNanos) {
    var entry = value(true, "PASSED", null, NOW.plusNanos(offsetNanos), NOW.minusSeconds(1), false, false);

    assertThat(CourseAiEnabledEntries.isAiEnabledFresh(entry, CLOCK)).isTrue();
    assertThat(CourseAiEnabledEntries.isCalibrationFresh(entry, CLOCK)).isFalse();
  }

  @Test
  void aMissingEntryDoesNotEnableEitherCache() {
    assertThat(CourseAiEnabledEntries.isAiEnabledFresh(null, CLOCK)).isFalse();
    assertThat(CourseAiEnabledEntries.isCalibrationFresh(null, CLOCK)).isFalse();
    assertThat(CourseAiEnabledEntries.failedAiEnabled(null)).isNull();
  }

  @ParameterizedTest
  @ValueSource(longs = {-1, 0, 1})
  void calibrationHasItsOwnDeadlineIndependentOfTheAiFlag(long offsetNanos) {
    var entry = value(false, "PENDING", REQUESTED, NOW.plusSeconds(60), NOW.plusNanos(offsetNanos), false, false);

    assertThat(CourseAiEnabledEntries.isCalibrationFresh(entry, CLOCK)).isEqualTo(offsetNanos > 0);
    assertThat(CourseAiEnabledEntries.isAiEnabledFresh(entry, CLOCK)).isTrue();
  }

  @ParameterizedTest(name = "IA={0}, estado={1}, solicitud={2}: permiso={3}")
  @MethodSource("confirmedStates")
  void onlyConfirmedStatesGrantCalibration(Boolean enabled, String status, boolean requested,
      CalibrationPermission expected) {
    var entry = value(enabled, status, requested ? REQUESTED : null,
        NOW.plusSeconds(60), NOW.plusSeconds(60), false, false);

    assertThat(CourseAiEnabledEntries.permissionFrom(entry)).isEqualTo(expected);
  }

  static Stream<Arguments> confirmedStates() {
    return Stream.of(
        Arguments.of(true, "PASSED", false, CalibrationPermission.ALLOWED),
        Arguments.of(true, "FAILED", false, CalibrationPermission.ALLOWED),
        Arguments.of(true, null, false, CalibrationPermission.ALLOWED),
        Arguments.of(false, "PENDING", true, CalibrationPermission.ALLOWED),
        Arguments.of(null, "PENDING", true, CalibrationPermission.ALLOWED),
        Arguments.of(false, "PENDING", false, CalibrationPermission.DENIED),
        Arguments.of(null, "PENDING", false, CalibrationPermission.DENIED),
        Arguments.of(false, "PASSED", true, CalibrationPermission.DENIED),
        Arguments.of(false, "FAILED", true, CalibrationPermission.DENIED),
        Arguments.of(false, "RUNNING", true, CalibrationPermission.DENIED),
        Arguments.of(false, "pending", true, CalibrationPermission.DENIED),
        Arguments.of(false, " PENDING ", true, CalibrationPermission.DENIED),
        Arguments.of(false, "", true, CalibrationPermission.DENIED),
        Arguments.of(false, null, false, CalibrationPermission.DENIED),
        Arguments.of(null, null, false, CalibrationPermission.DENIED));
  }

  @ParameterizedTest
  @MethodSource("allPreviouslyAllowedStates")
  void aFailedLookupOverridesAnyPreviouslyAllowedCalibration(Boolean enabled, String status) {
    var failed = value(enabled, status, REQUESTED, NOW.plusSeconds(60), NOW.plusSeconds(60), true, false);

    assertThat(CourseAiEnabledEntries.permissionFrom(failed)).isEqualTo(CalibrationPermission.UNAVAILABLE);
  }

  @ParameterizedTest
  @MethodSource("allPreviouslyAllowedStates")
  void aNotFoundResultOverridesPreviouslyAllowedCalibration(Boolean enabled, String status) {
    var missing = value(enabled, status, REQUESTED, NOW.plusSeconds(60), NOW.plusSeconds(60), false, true);

    assertThat(CourseAiEnabledEntries.permissionFrom(missing)).isEqualTo(CalibrationPermission.NOT_FOUND);
  }

  static Stream<Arguments> allPreviouslyAllowedStates() {
    return Stream.of(
        Arguments.of(true, "PASSED"),
        Arguments.of(true, "PENDING"),
        Arguments.of(true, null),
        Arguments.of(false, "PENDING"),
        Arguments.of(null, "PENDING"));
  }

  @Test
  void notFoundTakesPrecedenceWhenBothFailureFlagsArePresent() {
    var entry = value(true, "PENDING", REQUESTED, NOW, NOW, true, true);

    assertThat(CourseAiEnabledEntries.permissionFrom(entry)).isEqualTo(CalibrationPermission.NOT_FOUND);
  }

  @Test
  void aPreviousPositiveIsNeverReusedAsAuthorizationAfterRefreshFailure() {
    var stalePositive = value(true, "PASSED", REQUESTED, NOW.minusSeconds(1), NOW, false, false);

    assertThat(CourseAiEnabledEntries.failedAiEnabled(stalePositive)).isNull();
  }

  @Test
  void aPreviousNegativeCanContinueDenyingDuringTheBackoff() {
    var staleNegative = value(false, "FAILED", null, NOW.minusSeconds(1), NOW, false, false);

    assertThat(CourseAiEnabledEntries.failedAiEnabled(staleNegative)).isFalse();
  }

  @Test
  void anUnknownPreviousFlagCannotBecomeAPositiveDuringFailure() {
    var unknown = value(null, "PENDING", REQUESTED, NOW, NOW, false, false);

    assertThat(CourseAiEnabledEntries.failedAiEnabled(unknown)).isNull();
  }

  @Test
  void calibrationPendingDoesNotTurnTheAiFlagIntoTrue() {
    var pending = value(false, "PENDING", REQUESTED, NOW.plusSeconds(60), NOW.plusSeconds(60), false, false);

    assertThat(CourseAiEnabledEntries.permissionFrom(pending)).isEqualTo(CalibrationPermission.ALLOWED);
    assertThat(pending.aiEnabled()).isFalse();
    assertThat(CourseAiEnabledEntries.failedAiEnabled(pending)).isFalse();
  }

  private CachedValue value(Boolean enabled, String status, OffsetDateTime requested,
      Instant aiExpiry, Instant calibrationExpiry, boolean failed, boolean notFound) {
    return new CachedValue(enabled, status, requested, aiExpiry, calibrationExpiry, failed, notFound);
  }
}
