package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Estado de una fila de la cola de re-moderación (EP-08, H06-01). */
public enum RemoderationStatus {
  /** Espera un proveedor disponible. */
  PENDING,
  /** Resuelta; el texto ya se borró. */
  DONE,
  /** Agotó los reintentos; el texto ya se borró. */
  FAILED
}
