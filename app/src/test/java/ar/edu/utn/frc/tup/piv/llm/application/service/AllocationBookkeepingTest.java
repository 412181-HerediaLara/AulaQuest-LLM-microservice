package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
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
  void aReusedKeyOrARequestInProgressIsAConflict() {
    CallerIdentity actor = new CallerIdentity("service", UUID.randomUUID(), "request", null);
    UUID key = UUID.randomUUID();
    when(idempotency.replay(anyString(), any(), any(), anyString()))
        .thenThrow(new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED, "otro payload"))
        .thenThrow(new CodedException(CatalogCodes.LLM_REQUEST_IN_PROGRESS, "en curso"));

    assertThatThrownBy(() -> bookkeeping.replay(actor, key, "h"))
        .isInstanceOf(IdempotencyConflictException.class)
        .hasMessage("otro payload");
    assertThatThrownBy(() -> bookkeeping.replay(actor, key, "h"))
        .isInstanceOf(IdempotencyConflictException.class)
        .hasMessage("en curso");
  }

  @Test
  void anotherCodedFailureIsNotDisguisedAsAConflict() {
    CallerIdentity actor = new CallerIdentity("service", UUID.randomUUID(), "request", null);
    var failure = new CodedException(CatalogCodes.FORBIDDEN, "sin permiso");
    when(idempotency.replay(anyString(), any(), any(), anyString())).thenThrow(failure);

    assertThatThrownBy(() -> bookkeeping.replay(actor, UUID.randomUUID(), "h")).isSameAs(failure);
  }

  @Test
  void releasesTheAllocationRequestKey() {
    CallerIdentity actor = new CallerIdentity("service", UUID.randomUUID(), "request", null);
    UUID key = UUID.randomUUID();

    bookkeeping.release(actor, key);

    verify(idempotency).release("consumption.student-allocation.assign", actor, key);
  }
}
