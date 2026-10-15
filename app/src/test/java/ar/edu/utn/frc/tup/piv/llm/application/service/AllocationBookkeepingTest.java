package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

class AllocationBookkeepingTest {
  private final VerificationIdempotencyPort idempotency =
      mock(VerificationIdempotencyPort.class);
  private final AuditLoggingPort audit = mock(AuditLoggingPort.class);
  private final AllocationBookkeeping bookkeeping =
      new AllocationBookkeeping(idempotency, audit, new ObjectMapper(),
          mock(TransactionOperations.class));

  @Test
  void releasesTheAllocationRequestKey() {
    CallerIdentity actor = new CallerIdentity("service", UUID.randomUUID(), "request", null);
    UUID key = UUID.randomUUID();

    bookkeeping.release(actor, key);

    verify(idempotency).release("consumption.student-allocation.assign", actor, key);
  }
}
