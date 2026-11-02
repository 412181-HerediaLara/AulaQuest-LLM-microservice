package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

/** Legacy absolute-total commands cannot overwrite independent funding. */
public final class EconomicContractUpgradeRequired extends RuntimeException {
  /** Serialization identity. */
  private static final long serialVersionUID = 1L;

  /** Public explanation never includes financial source details. */
  public EconomicContractUpgradeRequired() {
    super("La cohorte contiene aportes independientes. Utilice la gestión de contribuciones.");
  }
}
