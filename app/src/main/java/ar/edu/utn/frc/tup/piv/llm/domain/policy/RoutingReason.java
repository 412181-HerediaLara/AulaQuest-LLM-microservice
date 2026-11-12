package ar.edu.utn.frc.tup.piv.llm.domain.policy;

/** Por dónde salió una llamada de IA ({@code ai_call_log.routing_reason}). */
public enum RoutingReason {
  /** La key del docente. */
  PERSONAL,
  /** La key de la organización, por ser el camino normal. */
  ORG,
  /** La key de la organización porque la del docente no pudo servir. */
  ORG_FALLBACK
}
