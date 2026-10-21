package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProviderCostCandidateCapacityTest {
  private final ProviderCostLedgerPort ledger = mock(ProviderCostLedgerPort.class);
  private final ProviderCostLedgerPort.Claim claim = new ProviderCostLedgerPort.Claim(UUID.randomUUID(), UUID.randomUUID());

  @Test
  void historicalTutorDoesNotAdoptTheNewCandidatePreview() {
    var session = new ProviderCostSession(ledger, claim, Instant.now().plusSeconds(30));
    assertFalse(session.filtersCandidates());
    assertTrue(session.canAfford(BigDecimal.TEN));
    session.unpricedCandidate();
    session.requireEconomicCandidate();
    verifyNoInteractions(ledger);
  }

  @Test
  void anUnaffordableCandidateDoesNotPreventTryingACheaperOneBeforeDispatch() {
    var session = new ProviderCostSession(ledger, claim, Instant.now().plusSeconds(30), true);
    when(ledger.capacity(claim)).thenReturn(BigDecimal.ONE);
    assertFalse(session.canAfford(BigDecimal.TEN));
    assertTrue(session.canAfford(new BigDecimal("0.5")));
    session.throwIfRejected();
    // Only total chain exhaustion turns a skipped candidate into a rejection.
    assertThrows(EconomicFailure.class, session::requireEconomicCandidate);
    assertThrows(EconomicFailure.class, session::throwIfRejected);
  }

  @Test
  void missingPriceOnlyBecomesFinancialFailureWhenTheChainExhausts() {
    var session = new ProviderCostSession(ledger, claim, Instant.now().plusSeconds(30), true);
    session.unpricedCandidate();
    session.throwIfRejected();
    assertThrows(EconomicFailure.class, session::requireEconomicCandidate);
    verifyNoInteractions(ledger);
  }
}
