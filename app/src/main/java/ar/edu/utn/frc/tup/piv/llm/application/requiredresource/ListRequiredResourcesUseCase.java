package ar.edu.utn.frc.tup.piv.llm.application.requiredresource;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RequiredResourceRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResourceState;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Lists the current active projection grouped as course challenges. */
@Service
public class ListRequiredResourcesUseCase {
  /** Contract state used when the resource has no calibration yet. */
  private static final String NO_CALIBRATION = RequiredResourceState.NO_CALIBRATION.name();
  /** Registry holding the authoritative active projection. */
  private final RequiredResourceRegistryPort registry;
  /** Calibration facts owned by this service. */
  private final RequiredResourceCalibrationPort calibration;

  /** @param registryParam registry authority
   * @param calibrationParam calibration reads */
  public ListRequiredResourcesUseCase(
      RequiredResourceRegistryPort registryParam,
      RequiredResourceCalibrationPort calibrationParam) {
    this.registry = registryParam;
    this.calibration = calibrationParam;
  }

  /** Lists active registered resources grouped by kind.
   * @param courseCohortId course cohort identity
   * @param filter calibration filter
   * @return grouped active resources */
  public CourseResources execute(UUID courseCohortId, Filter filter) {
    var rows = registry.findByCourse(courseCohortId).stream()
        .filter(RequiredResource::sourceActive)
        .filter(resource -> filter == Filter.ANY || matches(resource, filter))
        .toList();
    var courses = rows.stream()
        .filter(resource -> resource.resourceType() == RequiredResource.ResourceType.COURSE)
        .map(this::view)
        .toList();
    var challenges = rows.stream()
        .filter(resource -> resource.resourceType() == RequiredResource.ResourceType.CHALLENGE)
        .map(this::view)
        .toList();
    return new CourseResources(courseCohortId, courses, challenges);
  }

  private ResourceView view(RequiredResource resource) {
    return new ResourceView(resource.externalResourceId(), stateOf(resource));
  }

  private boolean matches(RequiredResource resource, Filter filter) {
    boolean exists = calibration.status(resource).isPresent();
    return switch (filter) {
      case EXISTS -> exists;
      case MISSING -> !exists;
      case RECALIBRATION_REQUIRED -> {
        String state = stateOf(resource);
        yield RequiredResourceState.RECALIBRATION_REQUIRED.name().equals(state)
            || RequiredResourceState.RECALIBRATION_REQUIRED_DEPLOYMENT_CHANGED.name().equals(state);
      }
      case ANY -> true;
    };
  }

  private String stateOf(RequiredResource resource) {
    return calibration.status(resource)
        .map(RequiredResourceCalibrationPort.CalibrationStatus::state)
        .orElse(NO_CALIBRATION);
  }

  /** Supported calibration filters. */
  public enum Filter { ANY, EXISTS, MISSING, RECALIBRATION_REQUIRED }

  /** Grouped projection of a course cohort.
   * @param courseCohortId course cohort identity
   * @param courses registered course rows
   * @param challenges registered challenge rows
   */
  public record CourseResources(UUID courseCohortId, List<ResourceView> courses,
      List<ResourceView> challenges) { }

  /** One registered resource view.
   * @param resourceId external resource identity
   * @param calibrationState contract calibration state
   */
  public record ResourceView(UUID resourceId, String calibrationState) { }
}
