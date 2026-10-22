package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Optional;
import java.util.UUID;

/** Suspensión compartida por revisión; no representa fondos autorizantes. */
public interface CredentialEconomicAvailabilityPort {
  /** @param key revisión
   * @return token de suspensión actual */
  Optional<UUID> suspension(Key key);

  /** @param key revisión que efectivamente falló */
  void suspend(Key key);

  /** @param key revisión probada
   * @param expectedSuspension token observado antes de la prueba
   * @param actor administrador autenticado
   * @return reapertura atómica y auditada */
  boolean reopen(Key key, UUID expectedSuspension, CallerIdentity actor);

  /** @param credentialId credencial
   * @param revision huella de configuración pública y revisión del secreto */
  record Key(UUID credentialId, String revision) { }
}
