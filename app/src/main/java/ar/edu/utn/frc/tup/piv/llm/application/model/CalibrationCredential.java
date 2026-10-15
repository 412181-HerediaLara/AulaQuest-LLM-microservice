package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Provider credential data exposed to calibration ports.
 * @param identity credential identity
 * @param secrets encrypted secret material
 * @param status provider status and configuration
 */
public record CalibrationCredential(Identity identity, Secrets secrets, Status status) {
  /** Provider credential identity.
   * @param id credential identifier
   * @param providerKey provider key
   * @param displayName credential name
   */
  public record Identity(UUID id, String providerKey, String displayName) { }

  /** Encrypted credential material.
   * @param encryptedSecrets encrypted secrets
   * @param nonce encryption nonce
   * @param mask secret mask
   */
  public record Secrets(byte[] encryptedSecrets, byte[] nonce, String mask) { }

  /** Provider credential status.
   * @param configuration provider configuration
   * @param state credential state
   * @param createdAt creation time
   */
  public record Status(Map<String, String> configuration, String state, Instant createdAt) { }
}
