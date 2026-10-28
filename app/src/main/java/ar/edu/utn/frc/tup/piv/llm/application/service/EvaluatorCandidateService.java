package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunHistoryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunHistoryPort.DeploymentResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort.CourseModelOption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderAvailabilityPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Modelos con los que un curso puede reintentar la calibración del Evaluador:
 * los mismos que acepta {@link CourseModelAssignmentService#assign}, con lo
 * que ya pasó al calibrarlos, para no repetir un modelo que no aprobó. */
@Service
public class EvaluatorCandidateService {
  /** Función de las asignaciones por curso, en minúscula como la guarda el puerto. */
  private static final String EVALUATOR = "evaluator";

  /** Modelos habilitados que ve el curso. */
  private final ModelDeploymentPort deployments;
  /** Asignación del Evaluador en el curso. */
  private final CourseModelAssignmentPort assignments;
  /** Proveedores instalados. */
  private final ProviderAvailabilityPort providers;
  /** Historial de calibraciones del curso. */
  private final CalibrationRunHistoryPort history;

  /** @param deploymentsParam modelos del curso
   * @param assignmentsParam asignaciones por curso
   * @param providersParam proveedores instalados
   * @param historyParam historial de calibraciones */
  public EvaluatorCandidateService(ModelDeploymentPort deploymentsParam, CourseModelAssignmentPort assignmentsParam,
      ProviderAvailabilityPort providersParam, CalibrationRunHistoryPort historyParam) {
    this.deployments = deploymentsParam;
    this.assignments = assignmentsParam;
    this.providers = providersParam;
    this.history = historyParam;
  }

  /** @param course curso
   * @param viewer docente que elige
   * @return los modelos que sirven de Evaluador, con su última calibración */
  public List<Candidate> list(UUID course, UUID viewer) {
    UUID principal = assignments.find(course, EVALUATOR)
        .map(CourseModelAssignmentPort.Assignment::principal).orElse(null);
    Map<UUID, DeploymentResult> last = history.lastResultsByDeployment(course).stream()
        .collect(Collectors.toMap(DeploymentResult::deploymentId, Function.identity(), (a, b) -> a));
    return deployments.courseOptions(course, viewer).stream()
        .filter(this::servesAsEvaluator)
        .map(option -> new Candidate(option.deployment().id(), option.deployment().provider(),
            option.deployment().modelId(), option.deployment().id().equals(principal),
            last.get(option.deployment().id())))
        .toList();
  }

  private boolean servesAsEvaluator(CourseModelOption option) {
    var deployment = option.deployment();
    if (!providers.isInstalled(deployment.provider())) {
      return false;
    }
    try {
      DeploymentKindRule.check(ModelFunction.EVALUATOR, option.kind(), deployment.modelId());
      return true;
    } catch (CodedException unsuitable) {
      return false;
    }
  }

  /** @param deploymentId modelo
   * @param providerKey proveedor del modelo
   * @param modelId modelo en el proveedor
   * @param current si es el Evaluador asignado hoy al curso (activo o pendiente)
   * @param lastCalibration último resultado del curso con este modelo, o
   *     {@code null} si nunca se calibró */
  public record Candidate(
      UUID deploymentId, String providerKey, String modelId, boolean current, DeploymentResult lastCalibration) { }
}
