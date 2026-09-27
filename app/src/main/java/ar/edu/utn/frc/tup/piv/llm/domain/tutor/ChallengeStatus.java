package ar.edu.utn.frc.tup.piv.llm.domain.tutor;

/** Estado de un desafío según la consulta externa (H03-T1). */
public enum ChallengeStatus {
  /** El desafío existe y está activo: se puede interactuar con el tutor sobre él. */
  ABIERTO,
  /** El desafío existe pero ya cerró: no se admiten nuevas interacciones. */
  CERRADO,
  /** No existe un desafío con ese identificador. */
  NO_EXISTE
}
