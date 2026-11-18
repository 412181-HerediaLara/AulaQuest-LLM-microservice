package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationVerification;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationVerificationSchedulerTest {
  private static final Instant DAY_ONE = Instant.parse("2026-11-18T04:00:00Z");

  private final UUID courseRun = UUID.randomUUID();
  private final UUID challengeRun = UUID.randomUUID();
  private final FakeRepository repository = new FakeRepository(List.of(
      new VerificationRepository.ActiveActivationOfCourse(UUID.randomUUID(), courseRun, UUID.randomUUID()),
      new VerificationRepository.ActiveActivationOfCourse(UUID.randomUUID(), challengeRun, UUID.randomUUID())));

  private CalibrationVerificationScheduler at(Instant instant) {
    return new CalibrationVerificationScheduler(repository, Clock.fixed(instant, ZoneOffset.UTC));
  }

  @Test
  void createsOneScheduledWindowPerActiveCalibrationOfCourseAndChallenge() {
    assertThat(at(DAY_ONE).scheduleWindows()).isEqualTo(2);

    assertThat(repository.windows.values()).hasSize(2)
        .allSatisfy(window -> {
          assertThat(window.origin()).isEqualTo(CalibrationVerification.Origin.SCHEDULED);
          assertThat(window.state()).isEqualTo(CalibrationVerification.Status.QUEUED);
          assertThat(window.windowKey()).isEqualTo("DAILY_2026-11-18");
        });
    assertThat(repository.windows.values()).extracting(CalibrationVerification::activationId)
        .containsExactlyInAnyOrder(courseRun, challengeRun);
  }

  @Test
  void runningTwiceTheSameDayCreatesNothingTheSecondTime() {
    at(DAY_ONE).scheduleWindows();

    assertThat(at(DAY_ONE.plus(Duration.ofHours(10))).scheduleWindows()).isZero();

    assertThat(repository.windows).hasSize(2);
  }

  @Test
  void theNextDayCreatesANewWindow() {
    at(DAY_ONE).scheduleWindows();

    assertThat(at(DAY_ONE.plus(Duration.ofDays(1))).scheduleWindows()).isEqualTo(2);

    assertThat(repository.windows).hasSize(4);
  }

  @Test
  void aFailureOnOneCalibrationDoesNotStopTheOthers() {
    repository.failFor = courseRun;

    assertThat(at(DAY_ONE).scheduleWindows()).isEqualTo(1);
    assertThat(repository.windows.values()).extracting(CalibrationVerification::activationId)
        .containsExactly(challengeRun);
  }

  @Test
  void theScheduledEntryPointSwallowsAFailureOfTheListing() {
    var scheduler = new CalibrationVerificationScheduler(new FakeRepository(List.of()) {
      @Override public List<ActiveActivationOfCourse> findActiveCalibrations() {
        throw new IllegalStateException("db down");
      }
    }, Clock.fixed(DAY_ONE, ZoneOffset.UTC));

    scheduler.daily();
  }

  @Test
  void theDailyEntryPointCreatesTheWindows() {
    at(DAY_ONE).daily();

    assertThat(repository.windows).hasSize(2);
  }

  private static class FakeRepository implements VerificationRepository {
    private final List<ActiveActivationOfCourse> active;
    private final Map<String, CalibrationVerification> windows = new LinkedHashMap<>();
    private UUID failFor;

    FakeRepository(List<ActiveActivationOfCourse> activeParam) {
      this.active = new ArrayList<>(activeParam);
    }

    @Override public List<ActiveActivationOfCourse> findActiveCalibrations() { return active; }
    @Override public Optional<CalibrationVerification> findWindow(UUID activationId, String windowKey) {
      return Optional.ofNullable(windows.get(activationId + "/" + windowKey));
    }
    @Override public Optional<CalibrationVerification> findVerification(UUID verificationId) { return Optional.empty(); }
    @Override public List<CalibrationVerification> findWindows(UUID cohortId) { return List.of(); }
    @Override public CalibrationVerification saveWindow(CalibrationVerification window) {
      if (window.activationId().equals(failFor)) {
        throw new IllegalStateException("insert failed");
      }
      return windows.computeIfAbsent(window.activationId() + "/" + window.windowKey(), key -> window);
    }
    @Override public Optional<CalibrationVerification> claimNext(String owner, Instant now, Duration lease) { return Optional.empty(); }
    @Override public void complete(CalibrationVerification window, VerificationResult result, Instant finishedAt,
        Instant retryAt, String safeErrorCode) { }
    @Override public void auditPolicy(PolicyAudit audit) { }
  }
}
