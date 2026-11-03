package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort;
import java.util.Optional;

/** Evidence references B8 passes to the B7 order boundary. A reference
 * is a pointer the verifier resolves with the monetary authority; it is
 * never a proof by itself. */
public final class MarketEvidence {
  /** A reservation carries no monetary claim. */
  public static final String RESERVATION = "b8:reservation";
  /** Declared Accounting hold prefix. */
  private static final String HOLD_PREFIX = "b8:hold:";
  /** Hold unknown to the caller; resolved by order or rejected. */
  private static final String UNKNOWN_HOLD = "b8:hold-unknown";

  private MarketEvidence() { }

  /** @param hold declared opaque hold, or null when unknown
   * @return persisted evidence reference */
  public static String hold(String hold) {
    if (hold == null) {
      return UNKNOWN_HOLD;
    }
    if (hold.isBlank() || hold.length() > MonetaryDebitVerificationPort.MAX_HOLD) {
      throw new MarketChannelException(MarketChannelException.Code.INVALID_REQUEST);
    }
    return HOLD_PREFIX + hold;
  }

  /** @param evidence persisted evidence reference
   * @return the declared hold; empty when unknown */
  public static Optional<String> declaredHold(String evidence) {
    if (UNKNOWN_HOLD.equals(evidence)) {
      return Optional.empty();
    }
    if (evidence == null || !evidence.startsWith(HOLD_PREFIX) || evidence.length() == HOLD_PREFIX.length()) {
      throw new MarketChannelException(MarketChannelException.Code.PAYMENT_EVIDENCE_MISMATCH);
    }
    return Optional.of(evidence.substring(HOLD_PREFIX.length()));
  }
}
