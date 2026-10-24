package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Suspensión compartida por revisión; no representa fondos autorizantes. */
public interface CredentialEconomicAvailabilityPort {
  /** @param key revisión
   * @return token de suspensión actual */
  Optional<UUID> suspension(Key key);

  /** @param key revisión
   * @return la suspensión vigente con su motivo y cuándo termina, si la hay */
  Optional<Suspension> current(Key key);

  /** @param key revisión que efectivamente falló */
  void suspend(Key key);

  /** Cuenta una falla de la key personal; con las seguidas de la política,
   * la suspende un rato.
   * @param key revisión que falló
   * @param policy cuántas seguidas y cuánto dura la espera */
  void recordFailure(Key key, FailurePolicy policy);

  /** Una llamada exitosa reinicia la cuenta de fallas y la espera.
   * @param key revisión que respondió */
  void recordSuccess(Key key);

  /** @param key revisión probada
   * @param expectedSuspension token observado antes de la prueba
   * @param actor administrador autenticado
   * @return reapertura atómica y auditada */
  boolean reopen(Key key, UUID expectedSuspension, CallerIdentity actor);

  /** @param threshold fallas seguidas que suspenden
   * @param base primera espera
   * @param max espera máxima, a la que se llega duplicando */
  record FailurePolicy(int threshold, Duration base, Duration max) { }

  /** @param id token de la suspensión
   * @param reason {@code PROVIDER_ECONOMIC_QUOTA} o {@code REPEATED_FAILURES}
   * @param since desde cuándo
   * @param until hasta cuándo, o {@code null} si solo se reabre rotando la key */
  record Suspension(UUID id, String reason, Instant since, Instant until) { }

  /** @param credentialId credencial
   * @param revision huella de configuración pública y revisión del secreto */
  record Key(UUID credentialId, String revision) { }
}
