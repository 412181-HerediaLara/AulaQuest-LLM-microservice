package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort.Scope;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.OrderView;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketChannelPort.Position;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.Caller;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.Reservation;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelCommands.Settlement;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Branches that need a precise interleaving; the PostgreSQL IT covers the real core. */
class MarketCreditChannelServiceTest {
  private static final String TRACE = "00-11111111111111111111111111111111-1111111111111111-01";
  private final UUID organization = UUID.randomUUID();
  private final UUID cohort = UUID.randomUUID();
  private final UUID pool = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final String order = UUID.randomUUID().toString();
  private final Caller caller = new Caller("tpi-market", organization, "r", TRACE);
  private MarketCapacityPort market;
  private MarketChannelPort channel;
  private MarketCreditChannelService service;

  @BeforeEach
  void setUp() {
    market = mock(MarketCapacityPort.class);
    channel = mock(MarketChannelPort.class);
    service = new MarketCreditChannelService(market, channel);
    when(channel.managed(any())).thenReturn(true);
    when(channel.directPool(any(), any())).thenReturn(Optional.of(pool));
  }

  @Test
  void concurrentIdenticalReservationIsReturnedInsteadOfAConflict() {
    when(channel.order(organization, "tpi-market", order)).thenReturn(Optional.empty(), Optional.of(view("RESERVED")));
    org.mockito.Mockito.doThrow(new IllegalStateException("raced")).when(market).reserve(any());
    assertThat(service.reserve(caller, reservation(5000)).state()).isEqualTo("RESERVED");
  }

  @Test
  void reservationFailuresAreClassifiedFromDurableState() {
    when(channel.order(organization, "tpi-market", order)).thenReturn(Optional.empty());
    org.mockito.Mockito.doThrow(new IllegalStateException("x")).when(market).reserve(any());
    when(market.inspect(any(Scope.class), any(UUID.class))).thenReturn(snapshot("OPEN"));
    expect(Code.ORDER_STATE_CONFLICT, () -> service.reserve(caller, reservation(5000)));
    org.mockito.Mockito.doThrow(new IdempotencyConflictException("x", null)).when(market).reserve(any());
    expect(Code.IDEMPOTENCY_CONFLICT, () -> service.reserve(caller, reservation(5000)));
    expect(Code.INVALID_REQUEST, () -> service.reserve(caller, reservation(0)));
    expect(Code.INVALID_REQUEST, () -> service.reserve(caller,
        new Reservation(cohort, " ", "offer", pool, student, 5000)));
    expect(Code.INVALID_REQUEST, () -> service.reserve(caller,
        new Reservation(null, order, "offer", pool, student, 5000)));
    expect(Code.INVALID_REQUEST, () -> service.reserve(caller,
        new Reservation(cohort, order, "offer", pool, null, 5000)));
    expect(Code.INVALID_REQUEST, () -> service.reserve(caller,
        new Reservation(cohort, order, "offer", null, student, 5000)));
    expect(Code.INVALID_REQUEST, () -> service.link(caller,
        new MarketChannelCommands.PoolLink(cohort, null, 5000)));
  }

  @Test
  void cancellationOfATerminalOrderIsANoOpAndRacesWithDeliveryAreReported() {
    when(channel.order(organization, "tpi-market", order)).thenReturn(Optional.of(view("REJECTED")));
    assertThat(service.cancel(caller, new Settlement(cohort, order, null, null)).state()).isEqualTo("REJECTED");
    verify(market, never()).cancel(any());
    when(channel.order(organization, "tpi-market", order)).thenReturn(Optional.of(view("RESERVED")),
        Optional.of(view("DELIVERED")));
    org.mockito.Mockito.doThrow(new IllegalStateException("terminal")).when(market).cancel(any());
    expect(Code.ALREADY_DELIVERED, () -> service.cancel(caller, new Settlement(cohort, order, null, "h")));
    when(channel.order(organization, "tpi-market", order)).thenReturn(Optional.of(view("RESERVED")));
    org.mockito.Mockito.doThrow(new IdempotencyConflictException("x", null)).when(market).cancel(any());
    expect(Code.IDEMPOTENCY_CONFLICT, () -> service.cancel(caller, new Settlement(cohort, order, null, "h")));
  }

  @Test
  void deliveryFailuresAreClassifiedFromDurableState() {
    when(channel.order(organization, "tpi-market", order)).thenReturn(Optional.of(view("CANCELLED")));
    org.mockito.Mockito.doThrow(new IllegalStateException("terminal")).when(market).deliver(any());
    expect(Code.ORDER_STATE_CONFLICT, () -> service.credit(caller, new Settlement(cohort, order, null, "h")));
    when(channel.order(organization, "tpi-market", order)).thenReturn(Optional.of(view("RECONCILIATION_REQUIRED")));
    expect(Code.DELIVERY_BLOCKED, () -> service.credit(caller, new Settlement(cohort, order, null, "h")));
    when(channel.managed(any())).thenReturn(false);
    expect(Code.CONTEXT_NOT_FOUND, () -> service.credit(caller, new Settlement(cohort, order, null, "h")));
  }

  @Test
  void callerAndCommandsCarryOnlyTechnicalCorrelatedIdentity() {
    CallerIdentity identity = caller.identity();
    assertThat(identity.user()).isFalse();
    assertThat(identity.delegatedUserId()).isNull();
    assertThat(caller.scope(cohort)).isEqualTo(new Scope(organization, cohort));
    assertThat(MarketChannelCommands.usd(5000)).isEqualByComparingTo("0.05");
    assertThat(MarketChannelCommands.credits(new BigDecimal("0.0501"))).isEqualTo(5010);
    expect(Code.INVALID_REQUEST, () -> MarketChannelCommands.usd(-10));
    assertThat(new MarketChannelCommands.PoolView(pool, "OPEN", 1, snapshot("OPEN").amounts(), 0, null).packagesAvailable())
        .isZero();
    assertThatThrownBy(() -> new MarketChannelPort.CloseRequest(new Scope(organization, cohort),
        CallerIdentity.ofUser(UUID.randomUUID(), "r", TRACE), pool)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new MarketChannelPort.CloseRequest(new Scope(organization, cohort),
        new CallerIdentity("s", null, "r", null), pool)).isInstanceOf(IllegalArgumentException.class);
    assertThat(new MarketChannelException(Code.INVALID_REQUEST).getMessage()).isEqualTo("INVALID_REQUEST");
  }

  private Reservation reservation(long credits) {
    return new Reservation(cohort, order, "offer", pool, student, credits);
  }

  private OrderView view(String state) {
    return new OrderView(UUID.randomUUID(), cohort, pool, student, new BigDecimal("0.05"), state, 1,
        new Position(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, false));
  }

  private MarketCapacityPort.CapSnapshot snapshot(String state) {
    return new MarketCapacityPort.CapSnapshot(pool, state, 1, new MarketCapacityPort.CapAmounts(BigDecimal.ONE,
        BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
  }

  private static void expect(Code code, ThrowingCallable call) {
    assertThatThrownBy(call).isInstanceOfSatisfying(MarketChannelException.class,
        failure -> assertThat(failure.code()).isEqualTo(code));
  }
}
