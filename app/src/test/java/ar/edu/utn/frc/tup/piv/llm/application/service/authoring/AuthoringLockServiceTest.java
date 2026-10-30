package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Tres validaciones insuficientes seguidas bloquean diez minutos desde la última. */
class AuthoringLockServiceTest {
  private static final Instant NOW = Instant.parse("2026-10-30T12:00:00Z");
  private static final AuthoringJob.Owner OWNER = new AuthoringJob.Owner(UUID.randomUUID(), UUID.randomUUID());

  private final AuthoringJobStore store = mock(AuthoringJobStore.class);
  private final RubricAuthoringProperties properties = new RubricAuthoringProperties();
  private final AuthoringLockService service = new AuthoringLockService(store, BundleFixtures.MAPPER, properties,
      Clock.fixed(NOW, ZoneOffset.UTC));

  private static AuthoringJobStore.FinishedJob finished(boolean sufficient, int minutesAgo) {
    String result = "{\"sufficient\":" + sufficient + ",\"missing\":[],\"fingerprint\":\"f\"}";
    return new AuthoringJobStore.FinishedJob(new AuthoringJob(UUID.randomUUID(), OWNER,
        AuthoringJobKind.RUBRIC_PREFLIGHT, AuthoringJobStatus.COMPLETED, 1,
        new AuthoringJob.Payload(null, result, null)), NOW.minusSeconds(minutesAgo * 60L));
  }

  private void recent(AuthoringJobStore.FinishedJob... jobs) {
    when(store.recentCompleted(eq(OWNER), eq(AuthoringJobKind.RUBRIC_PREFLIGHT), eq(3)))
        .thenReturn(new ArrayList<>(List.of(jobs)));
  }

  @Test
  void theThirdInsufficientInARowBlocksUntilTenMinutesAfterIt() {
    recent(finished(false, 2), finished(false, 4), finished(false, 6));

    var status = service.status(OWNER);

    assertThat(status.blocked()).isTrue();
    assertThat(status.blockedUntil()).isEqualTo(NOW.plusSeconds(8 * 60));
    assertThat(status.attemptsUsed()).isEqualTo(3);
    assertThatThrownBy(() -> service.requireUnblocked(OWNER))
        .isInstanceOfSatisfying(AuthoringBlockedException.class, e -> {
          assertThat(e.retryAfterSeconds()).isEqualTo(480);
          assertThat(e.blockedUntil()).isEqualTo(NOW.plusSeconds(480));
        });
  }

  @Test
  void oneOrTwoFailuresOnlyCountTheStreak() {
    recent(finished(false, 1), finished(false, 2));
    assertThat(service.status(OWNER)).isEqualTo(new AuthoringLockService.LockStatus(false, null, 2));
    service.requireUnblocked(OWNER);
  }

  @Test
  void aSufficientOneCutsTheStreak() {
    recent(finished(false, 1), finished(true, 2), finished(false, 3));
    assertThat(service.status(OWNER).attemptsUsed()).isEqualTo(1);
    assertThat(service.status(OWNER).blocked()).isFalse();
  }

  @Test
  void afterTenMinutesEverythingIsBackToZero() {
    recent(finished(false, 10), finished(false, 11), finished(false, 12));
    assertThat(service.status(OWNER)).isEqualTo(new AuthoringLockService.LockStatus(false, null, 0));
  }

  @Test
  void withoutHistoryNobodyIsBlockedAndALowerLimitApplies() {
    recent();
    assertThat(service.status(OWNER).blocked()).isFalse();
    properties.setMaxAttempts(1);
    when(store.recentCompleted(eq(OWNER), eq(AuthoringJobKind.RUBRIC_PREFLIGHT), eq(1)))
        .thenReturn(List.of(finished(false, 0)));
    assertThat(service.status(OWNER).blocked()).isTrue();
    assertThat(service.properties()).isSameAs(properties);
  }

  @Test
  void aCompletedJobWithoutResultCountsAsInsufficient() {
    var empty = new AuthoringJobStore.FinishedJob(new AuthoringJob(UUID.randomUUID(), OWNER,
        AuthoringJobKind.RUBRIC_PREFLIGHT, AuthoringJobStatus.COMPLETED, 1, new AuthoringJob.Payload(null, null, null)),
        NOW);
    recent(empty);
    assertThat(service.status(OWNER).attemptsUsed()).isEqualTo(1);
  }
}
