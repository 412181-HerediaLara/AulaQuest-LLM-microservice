package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InstitutionalCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Perfil y corridas institucionales sobre los repositorios existentes. */
@Component
public class InstitutionalCalibrationAdapter implements InstitutionalCalibrationPort {
  /** Corridas y perfil. */
  private final CalibrationRunRepository runs;
  /** Modelo candidato elegido. */
  private final ProviderCredentialRepository deployments;
  /** Organización de la llamada: cada una tiene su perfil institucional. */
  private final OrganizationScopeContext organizations;

  /** @param runsParam corridas y perfil
   * @param deploymentsParam modelos
   * @param organizationsParam organización de la llamada */
  public InstitutionalCalibrationAdapter(CalibrationRunRepository runsParam,
      ProviderCredentialRepository deploymentsParam, OrganizationScopeContext organizationsParam) {
    this.runs = runsParam;
    this.deployments = deploymentsParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<StartedRun> findByKey(UUID key) {
    return runs.findPlatformByKey(organizations.organizationFilter(), key).map(InstitutionalCalibrationAdapter::started);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<String> requestHash(UUID key) {
    return runs.platformRequestHash(organizations.organizationFilter(), key);
  }

  /** {@inheritDoc} */
  @Override
  public StartedRun start(UUID goldenSetVersionId, UUID rubricVersionId, UUID key, String requestHash,
      UUID actorId, UUID deploymentId) {
    var target = candidate(deploymentId);
    return started(runs.createPlatform(
        new CalibrationRunRepository.CalibrationTarget(rubricVersionId, goldenSetVersionId, target.id()),
        key, requestHash, actorId));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> profileRubric() {
    return runs.profile(organizations.organizationFilter()).map(CalibrationRunRepository.Profile::rubricVersionId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> latestRunRubric() {
    return runs.latestPlatformRunRubric(organizations.organizationFilter());
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> lockProfileRubric() {
    return runs.lockedProfileRubric(organizations.organizationFilter());
  }

  /** {@inheritDoc} */
  @Override
  public void requireCandidate(UUID deploymentId) {
    candidate(deploymentId);
  }

  private ProviderCredentialRepository.Deployment candidate(UUID deploymentId) {
    if (deploymentId != null) {
      return deployments.deployments().stream().filter(d -> deploymentId.equals(d.id())).findFirst()
          .orElseThrow(() -> CatalogCodes.unprocessable("El modelo elegido no es un candidato de calibración",
              "deployment_id", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of()));
    }
    // Sin candidato, el evaluador en uso: lo que muestra "Modelos LLM".
    return deployments.calibrationTarget().or(deployments::activeCandidate).orElseThrow(() -> new CodedException(
        CatalogCodes.LLM_CALIBRATION_TARGET_NOT_SELECTED, "Seleccione un modelo candidato para calibrar"));
  }

  private static StartedRun started(CalibrationRunRepository.Run run) {
    return new StartedRun(run.id(), run.rubricVersionId(), run.goldenSetVersionId(), run.state());
  }
}
