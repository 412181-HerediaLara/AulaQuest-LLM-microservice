package ar.edu.utn.frc.tup.piv.llm.application.requiredresource;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceCalibrationPort.CalibrationStatus;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceTestSupport.InMemoryCalibration;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceTestSupport.InMemoryRegistry;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResourceState;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GetCalibrationStatusUseCaseTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private InMemoryRegistry registry;
  private InMemoryCalibration calibration;
  private GetCalibrationStatusUseCase useCase;

  @BeforeEach
  void setUp() {
    registry = new InMemoryRegistry();
    calibration = new InMemoryCalibration();
    useCase = new GetCalibrationStatusUseCase(registry, calibration);
  }

  @Test
  void unregisteredCourseIsNotRegistered() {
    var status = useCase.course(COURSE);

    assertThat(status.registered()).isFalse();
    assertThat(status.calibrationState())
        .isEqualTo(RequiredResourceState.NO_CALIBRATION.name());
    assertThat(status.effectiveCalibrationId()).isNull();
  }

  @Test
  void registeredCourseWithoutCalibrationStaysRegistered() {
    registry.upsert(resource(RequiredResource.ResourceType.COURSE, COURSE));

    var status = useCase.course(COURSE);

    assertThat(status.registered()).isTrue();
    assertThat(status.calibrationState())
        .isEqualTo(RequiredResourceState.NO_CALIBRATION.name());
  }

  @Test
  void registeredCourseWithCalibrationReturnsState() {
    registry.upsert(resource(RequiredResource.ResourceType.COURSE, COURSE));
    UUID calibrationId = UUID.randomUUID();
    calibration.byCourse.put(COURSE, new CalibrationStatus("ACTIVE", calibrationId));

    var status = useCase.course(COURSE);

    assertThat(status.registered()).isTrue();
    assertThat(status.calibrationState()).isEqualTo("ACTIVE");
    assertThat(status.effectiveCalibrationId()).isEqualTo(calibrationId);
  }

  @Test
  void registeredChallengeUsesChallengeCalibration() {
    registry.upsert(resource(RequiredResource.ResourceType.CHALLENGE, CHALLENGE));
    UUID calibrationId = UUID.randomUUID();
    calibration.byChallenge.put(
        CHALLENGE + "|" + COURSE, new CalibrationStatus("RUNNING", calibrationId));

    var status = useCase.execute(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, COURSE);

    assertThat(status.registered()).isTrue();
    assertThat(status.calibrationState()).isEqualTo("RUNNING");
  }

  private static RequiredResource resource(RequiredResource.ResourceType type, UUID resourceId) {
    Instant now = Instant.parse("2026-10-01T12:00:00Z");
    return new RequiredResource(null, type, resourceId, COURSE, true, false, 1, null, now, now,
        null, null);
  }
}
