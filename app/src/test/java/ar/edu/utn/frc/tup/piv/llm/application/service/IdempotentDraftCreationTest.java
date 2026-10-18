package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class IdempotentDraftCreationTest {
  private static final String OPERATION = "test-next-version";
  private static final CallerIdentity ACTOR =
      new CallerIdentity("gateway", UUID.randomUUID(), null, null);

  record Draft(UUID id, BigDecimal weight) implements IdempotentDraftCreation.Draft { }

  private final VerificationIdempotencyPort idempotency = mock(VerificationIdempotencyPort.class);
  private final RecordingTransactionManager transactions = new RecordingTransactionManager();
  private final ObjectMapper mapper = new ObjectMapper();
  private final IdempotentDraftCreation creation =
      new IdempotentDraftCreation(idempotency, mapper, transactions);
  private final UUID key = UUID.randomUUID();
  private final IdempotentDraftCreation.Request request =
      new IdempotentDraftCreation.Request(OPERATION, ACTOR, key, "hash");
  private final AtomicInteger created = new AtomicInteger();

  private Draft create(UUID existing, boolean stillExists, Draft fresh) {
    return creation.createOnce(request, Draft.class,
        id -> stillExists && id.equals(existing), () -> {
          created.incrementAndGet();
          return fresh;
        });
  }

  @Test
  void theFirstRequestCreatesAndStoresTheResponseKeepingDecimalScale() {
    var fresh = new Draft(UUID.randomUUID(), new BigDecimal("30.0"));
    when(idempotency.replay(OPERATION, ACTOR, key, "hash")).thenReturn(Optional.empty());

    assertThat(create(null, false, fresh)).isEqualTo(fresh);

    var stored = ArgumentCaptor.forClass(JsonNode.class);
    verify(idempotency).complete(eq(OPERATION), eq(ACTOR), eq(key), eq(fresh.id()), stored.capture());
    assertThat(stored.getValue().toString()).contains("\"weight\":30.0");
    assertThat(transactions.commits()).isEqualTo(1);
  }

  @Test
  void aRetryReturnsTheStoredDraftWhileItStillExists() {
    var stored = new Draft(UUID.randomUUID(), new BigDecimal("30.0"));
    when(idempotency.replay(OPERATION, ACTOR, key, "hash"))
        .thenReturn(Optional.of(mapper.valueToTree(stored)));

    assertThat(create(stored.id(), true, new Draft(UUID.randomUUID(), BigDecimal.ONE)).id())
        .isEqualTo(stored.id());
    assertThat(created).hasValue(0);
    verify(idempotency, never()).complete(any(), any(), any(), any(), any());
  }

  @Test
  void aRetryAfterTheStoredDraftWasDeletedCreatesAnotherAndRebindsTheKey() {
    var deleted = new Draft(UUID.randomUUID(), BigDecimal.ONE);
    var fresh = new Draft(UUID.randomUUID(), BigDecimal.TEN);
    when(idempotency.replay(OPERATION, ACTOR, key, "hash"))
        .thenReturn(Optional.of(mapper.valueToTree(deleted)));

    assertThat(create(deleted.id(), false, fresh)).isEqualTo(fresh);
    assertThat(created).hasValue(1);
    verify(idempotency).complete(eq(OPERATION), eq(ACTOR), eq(key), eq(fresh.id()), any());
  }

  @Test
  void aFailedCreationRollsBackTheReservationInsteadOfReleasingIt() {
    when(idempotency.replay(OPERATION, ACTOR, key, "hash")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> creation.createOnce(request, Draft.class,
            id -> true, () -> {
              throw new IllegalStateException("no publicada");
            }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(transactions.rollbacks()).isEqualTo(1);
    assertThat(transactions.commits()).isZero();
    verify(idempotency, never()).release(any(), any(), any());
  }

  @Test
  void aFailureStoringTheResponseAlsoRollsBackTheCreatedDraft() {
    when(idempotency.replay(OPERATION, ACTOR, key, "hash")).thenReturn(Optional.empty());
    doThrow(new IllegalStateException("jsonb"))
        .when(idempotency).complete(any(), any(), any(), any(), any());

    assertThatThrownBy(() -> create(null, false, new Draft(UUID.randomUUID(), BigDecimal.ONE)))
        .isInstanceOf(IllegalStateException.class);
    assertThat(created).hasValue(1);
    assertThat(transactions.rollbacks()).isEqualTo(1);
    assertThat(transactions.commits()).isZero();
    verify(idempotency, never()).release(any(), any(), any());
  }

  @Test
  void anUnreadableStoredResponseIsAConflict() {
    when(idempotency.replay(OPERATION, ACTOR, key, "hash"))
        .thenReturn(Optional.of(mapper.createObjectNode().put("id", "no-es-uuid")));

    assertThatThrownBy(() -> create(null, true, null)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void theFingerprintDependsOnEveryPart() {
    UUID course = UUID.randomUUID();

    assertThat(IdempotentDraftCreation.fingerprint(course, UUID.randomUUID())).hasSize(64)
        .isNotEqualTo(IdempotentDraftCreation.fingerprint(course, UUID.randomUUID()));
    assertThat(IdempotentDraftCreation.fingerprint("a", "b"))
        .isEqualTo(IdempotentDraftCreation.fingerprint("a", "b"))
        .isNotEqualTo(IdempotentDraftCreation.fingerprint("ab", ""));
  }
}
