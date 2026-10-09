package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Cómo elige proveedor el router de moderación (EP-08, H05-05). */
public enum ModerationRoutingMode {
  /** Siempre el primero de la lista; los demás solo si falla (respaldo). */
  PRIORITY,
  /** Se turnan, un candidato cada uno (H04-03). */
  ROUND_ROBIN
}
