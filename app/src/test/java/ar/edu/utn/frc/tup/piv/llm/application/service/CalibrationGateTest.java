package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort.GoverningCalibration;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CalibrationGateTest {
  private static final Duration WAIT = Duration.ofHours(20);
  private final CalibratedRubricPort calibrated = mock(CalibratedRubricPort.class);
  private final OrganizationScopeContext organizations = mock(OrganizationScopeContext.class);
  private final UUID organization = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID challenge = UUID.randomUUID();

  private CalibrationGate gate(boolean everywhere, String csv) {
    return new CalibrationGate(calibrated, organizations, everywhere, csv, WAIT);
  }

  @Test
  void isOffByDefaultAndNeverAsksForTheCalibration() {
    when(organizations.optionalOrganizationFilter()).thenReturn(Optional.of(organization));
    var gate = gate(false, "");

    assertThat(gate.enabled()).isFalse();
    assertThat(gate.holds(challenge, course)).isFalse();
    verifyNoInteractions(calibrated);
  }

  @Test
  void canBeTurnedOnForOneOrganizationOnly() {
    var gate = gate(false, " " + organization + " , " + UUID.randomUUID());

    when(organizations.optionalOrganizationFilter()).thenReturn(Optional.of(organization));
    assertThat(gate.enabled()).isTrue();
    when(organizations.optionalOrganizationFilter()).thenReturn(Optional.of(UUID.randomUUID()));
    assertThat(gate.enabled()).isFalse();
    when(organizations.optionalOrganizationFilter()).thenReturn(Optional.empty());
    assertThat(gate.enabled()).isFalse();
  }

  @Test
  void canBeTurnedOnForEveryOrganization() {
    when(organizations.optionalOrganizationFilter()).thenReturn(Optional.empty());

    assertThat(gate(true, null).enabled()).isTrue();
  }

  @Test
  void holdsWhileTheCourseHasNoGoverningCalibrationAndLetsGoOnceItDoes() {
    var gate = gate(true, "");
    when(calibrated.governingOf(challenge, course)).thenReturn(Optional.empty());
    assertThat(gate.holds(challenge, course)).isTrue();

    when(calibrated.governingOf(challenge, course))
        .thenReturn(Optional.of(new GoverningCalibration(UUID.randomUUID(), UUID.randomUUID(), false)));
    assertThat(gate.holds(challenge, course)).isFalse();
  }

  @Test
  void theWaitExpiresOnceTheLimitIsReached() {
    var gate = gate(true, "");
    Instant now = Instant.parse("2026-11-19T20:00:00Z");

    assertThat(gate.expired(null, now)).isFalse();
    assertThat(gate.expired(now.minus(WAIT).plusSeconds(1), now)).isFalse();
    assertThat(gate.expired(now.minus(WAIT), now)).isTrue();
  }

  @Test
  void rejectsANonPositiveWait() {
    assertThatThrownBy(() -> new CalibrationGate(calibrated, organizations, true, "", Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
