package ar.edu.utn.frc.tup.piv.llm.application.requiredresource;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.ListRequiredResourcesUseCase.Filter;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceCalibrationPort.CalibrationStatus;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceTestSupport.InMemoryCalibration;
import ar.edu.utn.frc.tup.piv.llm.application.requiredresource.RequiredResourceTestSupport.InMemoryRegistry;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ListRequiredResourcesUseCaseTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private InMemoryRegistry registry;
  private InMemoryCalibration calibration;
  private ListRequiredResourcesUseCase useCase;

  @BeforeEach
  void setUp() {
    registry = new InMemoryRegistry();
    calibration = new InMemoryCalibration();
    useCase = new ListRequiredResourcesUseCase(registry, calibration);
  }

  @Test
  void anyReturnsActiveRegistrationsGroupedByKind() {
    registry.upsert(resource(RequiredResource.ResourceType.COURSE, COURSE, true));
    registry.upsert(resource(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, true));
    registry.upsert(resource(RequiredResource.ResourceType.CHALLENGE, UUID.randomUUID(), false));

    var result = useCase.execute(COURSE, Filter.ANY);

    assertThat(result.courseCohortId()).isEqualTo(COURSE);
    assertThat(result.courses()).hasSize(1);
    assertThat(result.challenges()).hasSize(1);
  }

  @Test
  void filtersByCalibrationPresence() {
    registry.upsert(resource(RequiredResource.ResourceType.CHALLENGE, CHALLENGE, true));
    calibration.byChallenge.put(CHALLENGE + "|" + COURSE, new CalibrationStatus("ACTIVE", UUID.randomUUID()));

    assertThat(useCase.execute(COURSE, Filter.EXISTS).challenges()).hasSize(1);
    assertThat(useCase.execute(COURSE, Filter.MISSING).challenges()).isEmpty();
  }

  @Test
  void recalibrationFilterUsesRegisteredState() {
    UUID other = UUID.randomUUID();
    registry.upsert(resource(RequiredResource.ResourceType.CHALLENGE, other, true));
    calibration.byChallenge.put(
        other + "|" + COURSE, new CalibrationStatus("RECALIBRATION_REQUIRED", UUID.randomUUID()));

    var result = useCase.execute(COURSE, Filter.RECALIBRATION_REQUIRED);

    assertThat(result.challenges()).hasSize(1);
    assertThat(result.challenges().get(0).calibrationState()).isEqualTo("RECALIBRATION_REQUIRED");
  }

  private static RequiredResource resource(
      RequiredResource.ResourceType type, UUID resourceId, boolean active) {
    Instant now = Instant.parse("2026-10-01T12:00:00Z");
    return new RequiredResource(null, type, resourceId, COURSE, active, true, 1, null, now, now,
        null, null);
  }
}
