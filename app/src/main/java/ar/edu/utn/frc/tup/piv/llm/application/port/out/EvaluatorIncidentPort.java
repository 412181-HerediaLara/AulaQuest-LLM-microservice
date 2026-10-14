package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.OpenEvaluatorIncident;
import java.util.Optional;
import java.util.UUID;

/** Persistence of evaluator-down incidents. */
public interface EvaluatorIncidentPort {
  /** Opens an incident only if none is already open.
   * @param reasonCode blind reason of the outage
   * @param deploymentId affected deployment, or null
   * @return the new incident, or empty if one was already open
   */
  Optional<OpenEvaluatorIncident> openIncidentIfNone(String reasonCode, UUID deploymentId);

  /** @return the current open incident, if any */
  Optional<OpenEvaluatorIncident> findOpenIncident();

  /** @param incidentId incident to resolve
   * @return true only if this call moved it from open to resolved
   */
  boolean resolveIncident(UUID incidentId);
}
