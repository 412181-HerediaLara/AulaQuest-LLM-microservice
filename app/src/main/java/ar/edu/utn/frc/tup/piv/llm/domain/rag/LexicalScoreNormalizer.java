package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** Normaliza el score del motor léxico a {@code [0,1]} (ADR-025, cierra el
 * punto abierto §12.3 #1). {@code ts_rank_cd} vive en un rango no acotado y
 * creciente, mientras que el coseno del modo CON IA vive en {@code [-1,1]}; sin
 * esta normalización la compuerta {@link SupportPolicy} compararía rangos
 * distintos con un mismo {@code minScore}. La regla es de dominio, no del
 * adaptador. */
public final class LexicalScoreNormalizer {

  /** El adaptador léxico delega la normalización acá. */
  private LexicalScoreNormalizer() { }

  /** Mapea monótonamente un ranking léxico no negativo a {@code [0,1)}.
   * @param rank valor crudo de {@code ts_rank_cd}, no negativo
   * @return {@code rank / (rank + 1)}; {@code 0.0} si el rank no es positivo */
  public static double normalize(double rank) {
    if (rank <= 0.0 || Double.isNaN(rank)) {
      return 0.0;
    }
    if (Double.isInfinite(rank)) {
      return 1.0;
    }
    return rank / (rank + 1.0);
  }
}
