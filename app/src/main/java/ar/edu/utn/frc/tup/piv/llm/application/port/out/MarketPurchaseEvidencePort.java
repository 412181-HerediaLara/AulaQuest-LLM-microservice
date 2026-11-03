package ar.edu.utn.frc.tup.piv.llm.application.port.out;

/** Financial command boundary. */
public interface MarketPurchaseEvidencePort {
  /** @param order immutable expected financial terms
   * @param action RESERVE, DELIVER, CANCEL or UNCERTAIN;
   *     uncertainty never asserts a payment outcome
   * @throws IllegalStateException if commercial evidence cannot establish the action */
  void requireEvidence(MarketCapacityPort.Order order, String action);

  /** @param cap reduction requiring verified commercial closure */
  void requireCapRelease(MarketCapacityPort.Cap cap);

  /** @param close local closure and its evidence reference
   * @return true only with verified closure and no unresolved auction award */
  default boolean canReleaseClosedOffer(MarketCapacityPort.Close close) {
    return false;
  }
}
