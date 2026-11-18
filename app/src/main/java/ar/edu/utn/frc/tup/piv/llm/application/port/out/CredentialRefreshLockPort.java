package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Serializa el refresco de los tokens de una credencial de alumno: dos
 * invocaciones concurrentes no deben refrescar dos veces. */
public interface CredentialRefreshLockPort {
  /** Toma el bloqueo de la credencial hasta el fin de la transacción en curso.
   * @param credentialId credencial cuyo secreto se va a refrescar */
  void lockCredential(UUID credentialId);
}
