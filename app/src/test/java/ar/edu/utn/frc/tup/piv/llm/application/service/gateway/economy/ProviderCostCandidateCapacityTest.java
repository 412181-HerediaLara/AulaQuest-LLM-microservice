package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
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
  void aBoundedAttemptKeepsTheOrganizationOfTheCaller() {
    UUID organization = UUID.randomUUID();
    Instant deadline = Instant.now().plusSeconds(30).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    var session = new ProviderCostSession(ledger, claim, deadline);
    var request = new PhysicalAttemptPort.Request(mock(PhysicalAttemptPort.Operation.class),
        mock(EconomicLedgerPort.Attempt.class), deadline.plusSeconds(60), organization);
    var bounded = ArgumentCaptor.forClass(PhysicalAttemptPort.Request.class);

    session.authorize(request, BigDecimal.ONE);

    verify(ledger).authorize(eq(claim), bounded.capture(), any());
    assertEquals(organization, bounded.getValue().organizationId());
    assertEquals(deadline, bounded.getValue().deadline());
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
