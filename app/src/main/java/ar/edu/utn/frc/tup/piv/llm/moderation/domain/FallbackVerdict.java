package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Resultado del respaldo sin IA (spec 20): qué regla coincidió, si alguna. */
public enum FallbackVerdict {
  /** Nada claro: queda PENDING, como sin respaldo. */
  NONE,
  /** Insulto dirigido a una persona: BLOCK MEDIA OFFENSIVE. */
  INSULT,
  /** Amenaza explícita: BLOCK ALTA THREAT. */
  THREAT,
  /** Odio o discriminación contra un grupo: BLOCK ALTA OFFENSIVE. */
  HATE,
  /** Posible autolesión: PENDING con prioridad, nunca BLOCK. */
  SELF_HARM
}
