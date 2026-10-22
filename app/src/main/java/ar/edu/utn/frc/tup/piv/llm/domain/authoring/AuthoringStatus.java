package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Estado durable de un pedido de ChangeSet. */
public enum AuthoringStatus {
  /** Aceptado y esperando turno en la cola. */
  PENDING,
  /** Reclamado por un worker; el lease evita dos ejecuciones a la vez. */
  GENERATING,
  /** ChangeSet validado y disponible para Prácticos. */
  READY,
  /** Falló de forma segura; el motivo queda en {@code failureCode}. */
  FAILED,
  /** Venció sin consumirse. */
  EXPIRED
}
