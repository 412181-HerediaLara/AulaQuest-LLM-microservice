package ar.edu.utn.frc.tup.piv.llm.domain.goldenset;

/** Límites defensivos para operaciones de lote de Golden Sets. */
public final class GoldenSetBatchLimits {
  /** Límite defensivo de versiones consultables en una solicitud. */
  public static final int MAX_VERSION_IDS = 100;

  private GoldenSetBatchLimits() { }
}
