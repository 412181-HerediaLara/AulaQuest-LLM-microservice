package ar.edu.utn.frc.tup.piv.llm.application.requiredresource;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RequiredResourceRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResourceState;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Reads calibration status without creating registry state. */
@Service
public class GetCalibrationStatusUseCase {
  /** Contract state used when the resource has no calibration yet. */
  private static final String NO_CALIBRATION = RequiredResourceState.NO_CALIBRATION.name();
  /** Registry used as the authority for the `registered` flag. */
  private final RequiredResourceRegistryPort registry;
  /** Calibration facts owned by this service. */
  private final RequiredResourceCalibrationPort calibration;

  /** @param registryParam registry authority
   * @param calibrationParam calibration reads */
  public GetCalibrationStatusUseCase(
      RequiredResourceRegistryPort registryParam,
      RequiredResourceCalibrationPort calibrationParam) {
    this.registry = registryParam;
    this.calibration = calibrationParam;
  }

  /** Reads the status of one registered resource.
   * @param type resource kind
   * @param resourceId external resource identity
   * @param courseCohortId course cohort identity
   * @return read-only status; never writes nor infers recalibration */
  public Status execute(RequiredResource.ResourceType type, UUID resourceId, UUID courseCohortId) {
    return registry
        .find(type, resourceId, courseCohortId)
        .map(this::statusOf)
        .orElseGet(Status::notRegistered);
  }

  /** Reads the status of the course registration itself.
   * @param courseCohortId course cohort identity
   * @return read-only status */
  public Status course(UUID courseCohortId) {
    return execute(RequiredResource.ResourceType.COURSE, courseCohortId, courseCohortId);
  }

  private Status statusOf(RequiredResource resource) {
    return calibration
        .status(resource)
        .map(status -> new Status(true, status.state(), status.calibrationId()))
        .orElseGet(() -> new Status(true, NO_CALIBRATION, null));
  }

  /** Status contract; contains no academic content.
   * @param registered whether the resource is registered
   * @param calibrationState contract calibration state
   * @param effectiveCalibrationId effective calibration run id, when any
   */
  public record Status(boolean registered, String calibrationState, UUID effectiveCalibrationId) {
    /** @return status of an unregistered resource */
    public static Status notRegistered() {
      return new Status(false, NO_CALIBRATION, null);
    }
  }
}
