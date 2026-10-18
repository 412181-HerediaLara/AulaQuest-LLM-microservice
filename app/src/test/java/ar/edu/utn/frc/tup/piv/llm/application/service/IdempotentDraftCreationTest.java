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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class IdempotentDraftCreationTest {
  private static final String OPERATION = "test-next-version";
  private static final CallerIdentity ACTOR =
      new CallerIdentity("gateway", UUID.randomUUID(), null, null);

  record Draft(UUID id, BigDecimal weight) { }

  private final VerificationIdempotencyPort idempotency = mock(VerificationIdempotencyPort.class);
  private final RecordingTransactionManager transactions = new RecordingTransactionManager();
  private final ObjectMapper mapper = new ObjectMapper();
  private final IdempotentDraftCreation creation =
      new IdempotentDraftCreation(idempotency, transactions);
  private final UUID key = UUID.randomUUID();
  private final IdempotentDraftCreation.Request request =
      new IdempotentDraftCreation.Request(OPERATION, ACTOR, key, "hash");
  private final AtomicInteger created = new AtomicInteger();

  private Draft create(Map<UUID, Draft> current, Draft fresh) {
    return creation.createOnce(request, id -> Optional.ofNullable(current.get(id)), () -> {
      created.incrementAndGet();
      return fresh;
    }, Draft::id);
  }

  private JsonNode storedId(UUID id) {
    return mapper.createObjectNode().put("id", id.toString());
  }

  @Test
  void theFirstRequestCreatesAndStoresOnlyTheDraftId() {
    var fresh = new Draft(UUID.randomUUID(), new BigDecimal("30.0"));
    when(idempotency.replay(OPERATION, ACTOR, key, "hash")).thenReturn(Optional.empty());

    assertThat(create(Map.of(), fresh)).isEqualTo(fresh);

    var stored = ArgumentCaptor.forClass(JsonNode.class);
    verify(idempotency).complete(eq(OPERATION), eq(ACTOR), eq(key), eq(fresh.id()), stored.capture());
    assertThat(stored.getValue()).isEqualTo(storedId(fresh.id()));
    assertThat(transactions.commits()).isEqualTo(1);
  }

  @Test
  void aRetryReturnsTheCurrentStateOfTheStoredDraft() {
    UUID id = UUID.randomUUID();
    var edited = new Draft(id, new BigDecimal("45.0"));
    when(idempotency.replay(OPERATION, ACTOR, key, "hash")).thenReturn(Optional.of(storedId(id)));

    assertThat(create(Map.of(id, edited), new Draft(UUID.randomUUID(), BigDecimal.ONE)))
        .isEqualTo(edited);
    assertThat(created).hasValue(0);
    verify(idempotency, never()).complete(any(), any(), any(), any(), any());
  }

  @Test
  void aRowStoredWithTheWholeResponseIsStillReplayedById() {
    var old = new Draft(UUID.randomUUID(), new BigDecimal("30.0"));
    when(idempotency.replay(OPERATION, ACTOR, key, "hash"))
        .thenReturn(Optional.of(mapper.valueToTree(old)));

    assertThat(create(Map.of(old.id(), old), null)).isEqualTo(old);
    assertThat(created).hasValue(0);
  }

  @Test
  void aRetryAfterTheStoredDraftWasDeletedCreatesAnotherAndRebindsTheKey() {
    var fresh = new Draft(UUID.randomUUID(), BigDecimal.TEN);
    when(idempotency.replay(OPERATION, ACTOR, key, "hash"))
        .thenReturn(Optional.of(storedId(UUID.randomUUID())));

    assertThat(create(Map.of(), fresh)).isEqualTo(fresh);
    assertThat(created).hasValue(1);
    verify(idempotency).complete(eq(OPERATION), eq(ACTOR), eq(key), eq(fresh.id()), any());
  }

  @Test
  void aFailedCreationRollsBackTheReservationInsteadOfReleasingIt() {
    when(idempotency.replay(OPERATION, ACTOR, key, "hash")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> creation.createOnce(request, id -> Optional.<Draft>empty(), () -> {
          throw new IllegalStateException("no publicada");
        }, Draft::id))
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

    assertThatThrownBy(() -> create(Map.of(), new Draft(UUID.randomUUID(), BigDecimal.ONE)))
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

    assertThatThrownBy(() -> create(Map.of(), null)).isInstanceOf(IllegalStateException.class);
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
