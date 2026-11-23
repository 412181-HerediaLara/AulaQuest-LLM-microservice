package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ToolCallingProbePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ToolCallingVerificationPort;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Probes a deployment for structured tool calls and records the ones that pass:
 * the requirement to assign them to a function that sends tools. */
@Service
public class ToolCallingVerificationService {
  /** Same text for a deployment of another organization and one that does not exist. */
  private static final String MODEL_NOT_FOUND = "El modelo no existe";
  /** Reason when the configuration changed while the probe was running. */
  static final String CONFIG_CHANGED = "CONFIG_CHANGED";
  /** Probe log. */
  private static final Logger LOG = LoggerFactory.getLogger(ToolCallingVerificationService.class);

  /** Sends the probe request. */
  private final ToolCallingProbePort probe;
  /** Keeps the verification of each deployment. */
  private final ToolCallingVerificationPort verifications;

  /** @param probeParam sends the probe request
   * @param verificationsParam keeps the verification of each deployment */
  public ToolCallingVerificationService(ToolCallingProbePort probeParam,
      ToolCallingVerificationPort verificationsParam) {
    this.probe = probeParam;
    this.verifications = verificationsParam;
  }

  /** @param deploymentId deployment to verify
   * @return whether it passed and, if not, why
   * @throws ResourceNotFoundException if it does not exist or is of another
   *     organization */
  public ToolCallingProbePort.Outcome verify(UUID deploymentId) {
    ToolCallingProbePort.Outcome outcome = probe.probe(deploymentId).orElseThrow(() -> new ResourceNotFoundException(MODEL_NOT_FOUND));
    if (outcome.verified() && !verifications.markVerified(deploymentId, outcome.fingerprint())) {
      // The configuration changed while the provider answered: the probe
      // verified something that is no longer the deployment.
      outcome = new ToolCallingProbePort.Outcome(false, CONFIG_CHANGED);
    }
    LOG.info("event=tool_calling_probe deployment={} verified={} reason={}", deploymentId, outcome.verified(),
        outcome.reason());
    return outcome;
  }
}
