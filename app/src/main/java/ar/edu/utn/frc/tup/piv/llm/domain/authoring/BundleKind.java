package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Para qué se arma un bundle v2: un curso entero o un desafío puntual. */
public enum BundleKind {
  /** Rúbrica y casos para todo un curso. */
  COURSE,
  /** Rúbrica y casos para un desafío, identificado por su {@code challenge_id}.
   */
  CHALLENGE
}
