package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Compuerta de calibración (decisión 8): encendida, un intento de un curso sin
 * calibración vigente espera; se evalúa al calibrarse o, vencido el plazo, con
 * la rúbrica vigente. Apagada por defecto. Usa el mismo resolutor que la
 * evaluación. */
@Component
public class CalibrationGate {
  /** Resolutor de la calibración que rige a un intento. */
  private final CalibratedRubricPort calibrated;
  /** Organización de la operación en curso. */
  private final OrganizationScopeContext organizations;
  /** Encendida para todas las organizaciones. */
  private final boolean everywhere;
  /** Organizaciones donde está encendida aunque no lo esté para todas. */
  private final Set<UUID> enabledOrganizations;
  /** Cuánto espera un intento antes de evaluarse sin calibración. */
  private final Duration maxWait;

  /** @param calibratedParam resolutor de la calibración que rige a un intento
   * @param organizationsParam organización de la operación en curso
   * @param everywhereParam enciende la compuerta para todas las organizaciones
   * @param organizationsCsv ids de organización con la compuerta encendida,
   *     separados por comas
   * @param maxWaitParam plazo de espera, contado desde el cierre del intento */
  @Autowired
  public CalibrationGate(
      CalibratedRubricPort calibratedParam,
      OrganizationScopeContext organizationsParam,
      @Value("${llm.evaluations.calibration-gate-enabled:false}") boolean everywhereParam,
      @Value("${llm.evaluations.calibration-gate-organizations:}") String organizationsCsv,
      @Value("${llm.evaluation.calibration-gate.max-wait:PT20H}") Duration maxWaitParam) {
    if (maxWaitParam == null || maxWaitParam.isZero() || maxWaitParam.isNegative()) {
      throw new IllegalArgumentException("llm.evaluation.calibration-gate.max-wait debe ser positivo");
    }
    this.calibrated = calibratedParam;
    this.organizations = organizationsParam;
    this.everywhere = everywhereParam;
    this.enabledOrganizations = Arrays.stream((organizationsCsv == null ? "" : organizationsCsv).split(","))
        .map(String::trim)
        .filter(id -> !id.isEmpty())
        .map(UUID::fromString)
        .collect(Collectors.toUnmodifiableSet());
    this.maxWait = maxWaitParam;
  }

  /** @return si la compuerta rige para la organización de la operación */
  public boolean enabled() {
    return everywhere
        || organizations.optionalOrganizationFilter().map(enabledOrganizations::contains).orElse(false);
  }

  /** @param challengeId desafío del intento, o nulo
   * @param courseCohortId curso del intento
   * @return si el intento tiene que esperar: la compuerta rige y el curso no
   *     tiene calibración aprobada y vigente */
  public boolean holds(UUID challengeId, UUID courseCohortId) {
    return enabled() && calibrated.governingOf(challengeId, courseCohortId).isEmpty();
  }

  /** @param since desde cuándo espera el intento, o nulo si recién llega
   * @param now instante de la consulta
   * @return si ya esperó el plazo y hay que evaluarlo sin calibración */
  public boolean expired(Instant since, Instant now) {
    return since != null && !since.plus(maxWait).isAfter(now);
  }
}
