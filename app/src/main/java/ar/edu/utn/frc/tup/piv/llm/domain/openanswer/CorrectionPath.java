package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

/** Qué camino resolvió una corrección de pregunta abierta. */
public enum CorrectionPath {
  /** Reglas sobre el material, sin modelos ni embeddings (LLM-EP12-H01). */
  NO_AI,
  /** Similitud por embeddings y, en la zona gris, un modelo juez por el AI
   * Gateway (LLM-EP12-H02). Solo en un curso con IA. */
  AI
}
