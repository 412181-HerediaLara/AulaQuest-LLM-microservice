package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderFundsAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.FundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.KeyFundsMovement;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.transaction.support.TransactionOperations;

class FundsBookkeepingTest {

  private static final UUID ADMIN = UUID.fromString("3f1c0a52-7a4e-4f7e-9b6d-5d0c2a1b9e11");
  private static final UUID KEY = UUID.fromString("9d3b0f7e-1c1a-4d55-8f0e-0b3c7f4a1111");
  private static final CallerIdentity ACTOR =
      new CallerIdentity("backoffice-service", ADMIN, "req-1", "00-abc-def-01");
  private static final String OPERATION = "consumption.provider-funds.declare";

  private final VerificationIdempotencyPort idempotency = mock(VerificationIdempotencyPort.class);
  private final ProviderFundsAuditPort audit = mock(ProviderFundsAuditPort.class);
  private final TransactionOperations transactions = mock(TransactionOperations.class);
  private final ObjectMapper mapper = new ObjectMapper();
  private final ProviderAdminAuditTrail trail = mock(ProviderAdminAuditTrail.class);
  private final FundsBookkeeping bookkeeping =
      new FundsBookkeeping(idempotency, audit, mapper, transactions, trail);

  @Test
  void aFirstTimeKeyReplaysNothing() {
    when(idempotency.replay(OPERATION, ACTOR, KEY, "h")).thenReturn(Optional.empty());

    assertThat(bookkeeping.replay(ACTOR, KEY, "h")).isEmpty();
  }

  @Test
  void aCompletedKeyReplaysTheStoredResponse() {
    var stored = mapper.createObjectNode().put("provider_key", "groq");
    when(idempotency.replay(OPERATION, ACTOR, KEY, "h")).thenReturn(Optional.of(stored));

    assertThat(bookkeeping.replay(ACTOR, KEY, "h")).contains(stored);
  }

  @Test
  void anotherPayloadOrARequestInProgressIsAConflict() {
    when(idempotency.replay(eq(OPERATION), any(), any(), anyString()))
        .thenThrow(new CodedException(CatalogCodes.LLM_IDEMPOTENCY_KEY_REUSED, "otro payload"))
        .thenThrow(new CodedException(CatalogCodes.LLM_REQUEST_IN_PROGRESS, "en curso"))
        .thenThrow(new CodedException(CatalogCodes.LLM_REQUEST_IN_PROGRESS, "traducida"));

    assertThatThrownBy(() -> bookkeeping.replay(ACTOR, KEY, "h"))
        .isInstanceOf(IdempotencyConflictException.class)
        .hasMessage("otro payload");
    assertThatThrownBy(() -> bookkeeping.replay(ACTOR, KEY, "h"))
        .isInstanceOf(IdempotencyConflictException.class)
        .hasMessage("en curso");
    assertThatThrownBy(() -> bookkeeping.replay(ACTOR, KEY, "h"))
        .isInstanceOf(IdempotencyConflictException.class)
        .hasMessage("traducida");
  }

  @Test
  void anotherCodedFailureIsNotDisguisedAsAConflict() {
    var failure = new CodedException(CatalogCodes.FORBIDDEN, "sin permiso");
    when(idempotency.replay(eq(OPERATION), any(), any(), anyString())).thenThrow(failure);

    assertThatThrownBy(() -> bookkeeping.replay(ACTOR, KEY, "h")).isSameAs(failure);
  }

  @Test
  void aTranslatedErrorWithAnotherCauseIsNotDisguisedAsAConflict() {
    var failure = new InvalidDataAccessApiUsageException("uso incorrecto de la API");
    when(idempotency.replay(eq(OPERATION), any(), any(), anyString())).thenThrow(failure);

    assertThatThrownBy(() -> bookkeeping.replay(ACTOR, KEY, "h")).isSameAs(failure);
  }

  @Test
  void releaseFreesTheKey() {
    bookkeeping.release(ACTOR, KEY);

    verify(idempotency).release(OPERATION, ACTOR, KEY);
  }

  @Test
  void commitWritesAuditsAndClosesTheKeyInsideOneTransaction() {
    var inside = new AtomicBoolean();
    org.mockito.Mockito.doAnswer(
            call -> {
              inside.set(true);
              call.<java.util.function.Consumer<Object>>getArgument(0).accept(null);
              inside.set(false);
              return null;
            })
        .when(transactions)
        .executeWithoutResult(any());
    var entry =
        new ProviderFundsEntry(
            UUID.randomUUID(),
            "groq",
            new BigDecimal("40.0000"),
            "recarga",
            ADMIN,
            Instant.parse("2026-10-10T14:00:00Z"));
    var response = bookkeeping.newNode().put("provider_key", "groq");
    var wrote = new AtomicBoolean();

    bookkeeping.commit(
        () -> wrote.set(inside.get()), ACTOR, KEY, entry, response);

    assertThat(wrote).isTrue();
    var details = ArgumentCaptor.forClass(String.class);
    var order = inOrder(audit, idempotency);
    order
        .verify(audit)
        .record(
            eq("consumption.provider-funds.declared"),
            eq("ai-provider-funds"),
            eq(entry.id()),
            eq(ACTOR),
            details.capture());
    order.verify(idempotency).complete(OPERATION, ACTOR, KEY, entry.id(), response);
    assertThat(details.getValue())
        .contains("\"provider_key\":\"groq\"")
        .contains("\"amount_usd\":\"40.0000\"")
        .contains("\"reason\":\"recarga\"");
    // El camino legado por proveedor no tiene key: no publica nada a Backoffice.
    org.mockito.Mockito.verifyNoInteractions(trail);
  }

  @Test
  void aKeyMovementIsAuditedAndAnnouncedInsideTheSameTransaction() {
    var inside = runningTransaction();
    UUID credential = UUID.randomUUID();
    var movement = movement(FundsMovement.TOP_UP);
    var response = bookkeeping.newNode().put("funded_usd", "55.0000");
    var announcedInside = new AtomicBoolean();
    org.mockito.Mockito.doAnswer(call -> {
      announcedInside.set(inside.get());
      return null;
    }).when(trail).fundsMoved(any(), any(), any(), any());

    var stored = bookkeeping.commitKeyMovement(() -> { }, ACTOR, KEY, movement, credential, () -> response);

    assertThat(stored).isSameAs(response);
    assertThat(announcedInside).isTrue();
    var details = ArgumentCaptor.forClass(String.class);
    var order = inOrder(trail, audit, idempotency);
    order.verify(trail).fundsMoved(movement, credential, ACTOR, new BigDecimal("55.0000"));
    order.verify(audit).record(eq("consumption.credential-funds.top_up"), eq("ai-provider-funds"),
        eq(movement.entry().id()), eq(ACTOR), details.capture());
    order.verify(idempotency).complete(OPERATION, ACTOR, KEY, movement.entry().id(), response);
    assertThat(details.getValue())
        .contains("\"credential_id\":\"" + credential + "\"")
        .contains("\"movement\":\"TOP_UP\"");
  }

  @Test
  void aKeyMovementWithoutAStoredBalanceIsAnnouncedWithoutIt() {
    runningTransaction();
    UUID credential = UUID.randomUUID();
    var movement = movement(FundsMovement.SET);

    bookkeeping.commitKeyMovement(() -> { }, ACTOR, KEY, movement, credential, () -> bookkeeping.newNode());
    bookkeeping.commitKeyMovement(() -> { }, ACTOR, KEY, movement, credential, () -> null);

    verify(trail, org.mockito.Mockito.times(2)).fundsMoved(movement, credential, ACTOR, null);
    verify(audit, org.mockito.Mockito.times(2)).record(
        eq("consumption.credential-funds.set"), anyString(), any(), any(), anyString());
  }

  @Test
  void ifTheAnnouncementFailsNothingIsAuditedNorClosed() {
    runningTransaction();
    var movement = movement(FundsMovement.SET);
    org.mockito.Mockito.doThrow(new IllegalStateException("outbox caído"))
        .when(trail).fundsMoved(any(), any(), any(), any());

    assertThatThrownBy(() -> bookkeeping.commitKeyMovement(
        () -> { }, ACTOR, KEY, movement, UUID.randomUUID(), () -> bookkeeping.newNode()))
        .hasMessage("outbox caído");

    verify(audit, org.mockito.Mockito.never()).record(anyString(), anyString(), any(), any(), anyString());
    verify(idempotency, org.mockito.Mockito.never()).complete(anyString(), any(), any(), any(), any());
  }

  private AtomicBoolean runningTransaction() {
    var inside = new AtomicBoolean();
    org.mockito.Mockito.doAnswer(
            call -> {
              inside.set(true);
              try {
                call.<java.util.function.Consumer<Object>>getArgument(0).accept(null);
              } finally {
                inside.set(false);
              }
              return null;
            })
        .when(transactions)
        .executeWithoutResult(any());
    return inside;
  }

  private static KeyFundsMovement movement(FundsMovement kind) {
    return new KeyFundsMovement(kind, new ProviderFundsEntry(
        UUID.randomUUID(), "groq", new BigDecimal("15.0000"), "ajuste", ADMIN, Instant.parse("2026-11-20T14:00:00Z")));
  }
}
