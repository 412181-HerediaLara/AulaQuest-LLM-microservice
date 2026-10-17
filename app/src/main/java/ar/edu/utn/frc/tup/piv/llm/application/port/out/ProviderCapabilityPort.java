package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Read-only query for certified model context metadata from the AI Gateway. */
public interface ProviderCapabilityPort {
  /** Smallest valid certified context window. */
  long MIN_CONTEXT_WINDOW_TOKENS = 1;

  /** @param deploymentId selected model deployment
   * @return signed/versioned capability snapshot, absent when unavailable
   */
  Optional<CapabilitySnapshot> findByDeployment(UUID deploymentId);

  /** Capability metadata bound to one deployment.
   * @param deploymentId selected deployment identifier
   * @param deploymentVersion active deployment version
   * @param context certified context window and tokenizer
   * @param attestation signed Gateway metadata version
   * @param observedAt time the Gateway observed this metadata
   */
  record CapabilitySnapshot(
      UUID deploymentId,
      String deploymentVersion,
      ContextWindow context,
      Attestation attestation,
      Instant observedAt) {

    /** Validates certified, deployment-bound metadata. */
    public CapabilitySnapshot {
      if (deploymentId == null || isBlank(deploymentVersion) || context == null
          || attestation == null || observedAt == null) {
        throw new IllegalArgumentException("Certified provider capability metadata is incomplete");
      }
    }

    /** @return certified context window in tokens */
    public long contextWindowTokens() {
      return context.contextWindowTokens();
    }

    /** @return certified tokenizer identifier */
    public String tokenizerId() {
      return context.tokenizerId();
    }

    /** @return Gateway snapshot version */
    public String snapshotVersion() {
      return attestation.snapshotVersion();
    }

    /** @return Gateway signature for the snapshot */
    public String signature() {
      return attestation.signature();
    }
  }

  /** Certified context window.
   * @param contextWindowTokens maximum context token count
   * @param tokenizerId tokenizer identifier
   */
  record ContextWindow(long contextWindowTokens, String tokenizerId) {
    /** Validates the certified context values. */
    public ContextWindow {
      if (contextWindowTokens < MIN_CONTEXT_WINDOW_TOKENS || isBlank(tokenizerId)) {
        throw new IllegalArgumentException("Certified context window metadata is invalid");
      }
    }
  }

  /** Version and signature returned by the Gateway.
   * @param snapshotVersion metadata snapshot version
   * @param signature Gateway signature for the snapshot
   */
  record Attestation(String snapshotVersion, String signature) {
    /** Validates the signed snapshot metadata. */
    public Attestation {
      if (isBlank(snapshotVersion) || isBlank(signature)) {
        throw new IllegalArgumentException("Gateway capability attestation is incomplete");
      }
    }
  }

  /** @param value candidate string
   * @return whether the value is null or blank
   */
  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
