package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

/** Zona en la que cae una similitud respecto de los umbrales (LLM-EP12-H02). */
public enum SimilarityBand {
  /** Alcanza para aceptar sin consultar al modelo. */
  ACCEPT,
  /** Intermedia: decide el modelo juez. */
  GRAY,
  /** No alcanza: se rechaza sin consultar al modelo. */
  REJECT
}
