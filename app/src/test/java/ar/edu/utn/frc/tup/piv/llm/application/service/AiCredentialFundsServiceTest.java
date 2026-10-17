package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderFundsEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiProviderFundsPort.GlobalKey;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Tarea 10131: fondos y consumo por key global. */
class AiCredentialFundsServiceTest {
  private static final UUID KEY_A = UUID.randomUUID();
  private static final UUID KEY_B = UUID.randomUUID();
  private static final UUID ADMIN = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-10-16T12:00:00Z");

  private final AiProviderFundsPort funds = mock(AiProviderFundsPort.class);
  private final AiConsumptionQueryPort queries = mock(AiConsumptionQueryPort.class);
  private final FundsBookkeeping bookkeeping = mock(FundsBookkeeping.class);
  private final AiCredentialFundsService service =
      new AiCredentialFundsService(funds, queries, bookkeeping, Clock.fixed(NOW, ZoneOffset.UTC));
  private final CallerIdentity actor = CallerIdentity.ofUser(ADMIN, "req", null);

  @Test
  void twoAccountsOfTheSameProviderHaveTheirOwnBalance() {
    when(funds.globalKeys()).thenReturn(List.of(new GlobalKey(KEY_A, "openai-compatible", "Groq A"),
        new GlobalKey(KEY_B, "openai-compatible", "Groq B")));
    when(funds.latestByCredential()).thenReturn(Map.of(KEY_A, new ProviderFundsEntry(UUID.randomUUID(),
        "openai-compatible", new BigDecimal("10.0000"), "carga", ADMIN, NOW)));
    when(queries.consumedByCredential(false)).thenReturn(Map.of(KEY_A, new BigDecimal("2.5"),
        KEY_B, new BigDecimal("1")));

    var balances = service.credentials(false);

    assertThat(balances).extracting(AiCredentialFundsService.CredentialBalance::displayName)
        .containsExactly("Groq A", "Groq B");
    assertThat(balances.get(0).remainingUsd()).isEqualByComparingTo("7.5");
    assertThat(balances.get(1).fundedUsd()).isEqualByComparingTo("0");
    assertThat(balances.get(1).lastUpdate()).isNull();
  }

  @Test
  void declaringFundsAppendsAnEntryForTheKeyThroughTheBookkeeping() {
    UUID idempotency = UUID.randomUUID();
    when(bookkeeping.replay(eq(actor), eq(idempotency), anyString())).thenReturn(Optional.empty());
    when(bookkeeping.newNode()).thenReturn(new ObjectMapper().createObjectNode());
    when(funds.globalKeys()).thenReturn(List.of(new GlobalKey(KEY_A, "openai-compatible", "Groq A")));
    when(queries.consumedByCredential(false)).thenReturn(Map.of());

    var result = service.declare(KEY_A, "25.5", " carga A ", idempotency, actor);

    assertThat(result.fundedUsd()).isEqualByComparingTo("25.5");
    assertThat(result.credentialId()).isEqualTo(KEY_A);
    assertThat(result.lastUpdate().reason()).isEqualTo("carga A");
    var write = org.mockito.ArgumentCaptor.forClass(Runnable.class);
    verify(bookkeeping).commit(write.capture(), eq(actor), eq(idempotency), any(), any());
    write.getValue().run();
    verify(funds).appendForCredential(any(), eq(KEY_A));
  }

  @Test
  void aRepeatedRequestReturnsTheStoredAnswer() {
    UUID idempotency = UUID.randomUUID();
    var stored = new ObjectMapper().createObjectNode()
        .put("id", UUID.randomUUID().toString()).put("credential_id", KEY_A.toString())
        .put("provider_key", "openai-compatible").put("display_name", "Groq A").put("amount_usd", "5.0000")
        .put("consumed_usd", "1").put("reason", "carga").put("created_by", ADMIN.toString())
        .put("created_at", NOW.toString());
    when(bookkeeping.replay(eq(actor), eq(idempotency), anyString())).thenReturn(Optional.of(stored));

    var result = service.declare(KEY_A, "5", "carga", idempotency, actor);

    assertThat(result.remainingUsd()).isEqualByComparingTo("4");
    verify(funds, never()).append(any());
  }

  @Test
  void anUnknownKeyIsA404AndReleasesTheIdempotencyKey() {
    UUID idempotency = UUID.randomUUID();
    when(bookkeeping.replay(eq(actor), eq(idempotency), anyString())).thenReturn(Optional.empty());
    when(funds.globalKeys()).thenReturn(List.of());

    assertThatThrownBy(() -> service.declare(KEY_A, "5", "carga", idempotency, actor))
        .isInstanceOf(ResourceNotFoundException.class);
    verify(bookkeeping).release(actor, idempotency);
  }

  @Test
  void theReasonAndTheAdminAreRequired() {
    assertThatThrownBy(() -> service.declare(KEY_A, "5", " ", UUID.randomUUID(), actor))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.declare(KEY_A, "5", "x".repeat(501), UUID.randomUUID(), actor))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> service.declare(KEY_A, "5", "carga", UUID.randomUUID(), null))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }
}
