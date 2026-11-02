package ar.edu.utn.frc.tup.piv.llm.adapter.out.market;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketPurchaseEvidencePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Claim;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MonetaryDebitVerificationPort.Status;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketEvidence;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** B8 evidence for the B7 order boundary (PROPUESTO). It exists only
 * while the disabled channel is switched on, and only the monetary
 * authority, via {@link MonetaryDebitVerificationPort}, establishes a
 * debit. Without an agreed verifier, delivery and cancellation fail. */
@Component
@ConditionalOnProperty(name = "llm.credits.market.enabled", havingValue = "true")
public final class VerifiedMarketPurchaseEvidence implements MarketPurchaseEvidencePort {
  /** Absent until Mercado, Accounting and security agree a verifiable proof. */
  private final Optional<MonetaryDebitVerificationPort> verifier;

  /** @param verifierParam agreed monetary verifier; absent today */
  public VerifiedMarketPurchaseEvidence(Optional<MonetaryDebitVerificationPort> verifierParam) {
    verifier = verifierParam;
  }

  @Override
  public void requireEvidence(MarketCapacityPort.Order order, String action) {
    switch (action) {
      case "RESERVE" -> {
        if (!MarketEvidence.RESERVATION.equals(order.evidence())) {
          throw new MarketChannelException(Code.PAYMENT_EVIDENCE_MISMATCH);
        }
      }
      case "DELIVER" -> require(order, Status.COMMITTED);
      case "CANCEL" -> require(order, Status.RELEASED);
      // UNCERTAIN asserts no payment outcome in B7, but B8 has no route or
      // agreed evidence that marks an order uncertain: closed until agreed.
      default -> throw new MarketChannelException(Code.ORDER_STATE_CONFLICT);
    }
  }

  @Override
  public void requireCapRelease(MarketCapacityPort.Cap cap) {
    // Reducing a commercial pool still needs an agreed commercial closure.
    throw new IllegalStateException("Commercial pool reduction is pending team agreement");
  }

  private void require(MarketCapacityPort.Order order, Status expected) {
    var claim = new Claim(order.scope().organizationId(), order.student(), order.reference(),
        MarketEvidence.declaredHold(order.evidence()).orElse(null));
    var answer = verifier.map(port -> port.verify(claim)).orElseGet(MonetaryDebitVerificationPort.Verification::unverifiable);
    if (answer == null || answer.status() == Status.UNVERIFIABLE) {
      throw new MarketChannelException(Code.PAYMENT_UNVERIFIABLE);
    }
    if (!answer.binds(claim)) {
      throw new MarketChannelException(Code.PAYMENT_EVIDENCE_MISMATCH);
    }
    if (answer.status() != expected) {
      throw new MarketChannelException(rejection(answer.status()));
    }
  }

  private static Code rejection(Status actual) {
    return switch (actual) {
      case COMMITTED -> Code.PAYMENT_COMMITTED;
      case HELD -> Code.PAYMENT_HELD;
      case RELEASED -> Code.PAYMENT_RELEASED;
      default -> Code.PAYMENT_UNVERIFIABLE;
    };
  }
}
