package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort.Cancellation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort.Context;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort.LimitChange;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingRequestPort.Request;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FundingRequestPortTest {
  @Test
  void contextRequiresHumanActorIdentityAndKey() {
    var valid = context();
    assertThatThrownBy(() -> new Context(null, valid.actor(), valid.key())).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Context(valid.checkpoint(), null, valid.key())).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Context(valid.checkpoint(), valid.actor(), null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  void limitsRequireExplicitScopeAndExactMoney() {
    var context = context();
    assertThat(new LimitChange(context, "COHORT", UUID.randomUUID(), BigDecimal.ONE, 0).amountUsd()).isEqualByComparingTo("1");
    assertThat(new LimitChange(context, "BACKING_GROUP", UUID.randomUUID(), BigDecimal.ZERO, 1).expectedVersion()).isEqualTo(1);
    for (String kind : new String[] {null, "", "KEY", "USER"}) {
      assertThatThrownBy(() -> new LimitChange(context, kind, UUID.randomUUID(), BigDecimal.ONE, 0))
          .isInstanceOf(IllegalArgumentException.class);
    }
    assertThatThrownBy(() -> new LimitChange(context, "COHORT", UUID.randomUUID(), BigDecimal.ONE, -1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new LimitChange(context, "COHORT", UUID.randomUUID(), new BigDecimal("0.00001"), 0))
        .isInstanceOf(RuntimeException.class);
  }

  @Test
  void requestsRequirePositiveExactAmountAndStableRevision() {
    var context = context();
    for (BigDecimal amount : new BigDecimal[] {BigDecimal.ZERO, new BigDecimal("-1"), new BigDecimal("0.00001")}) {
      assertThatThrownBy(() -> new Request(context, UUID.randomUUID(), "a".repeat(64), null, amount))
          .isInstanceOf(RuntimeException.class);
    }
    for (String revision : new String[] {null, "", "revision", "A".repeat(64)}) {
      assertThatThrownBy(() -> new Request(context, UUID.randomUUID(), revision, null, BigDecimal.ONE))
          .isInstanceOf(IllegalArgumentException.class);
    }
    var request = new Request(context, UUID.randomUUID(), "a".repeat(64), null, BigDecimal.ONE);
    assertThat(request.amountUsd()).isEqualByComparingTo("1");
    assertThat(new Cancellation(context, UUID.randomUUID()).context()).isEqualTo(context);
    assertThatThrownBy(() -> new Cancellation(context, null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Cancellation(null, UUID.randomUUID())).isInstanceOf(NullPointerException.class);
  }

  private Context context() {
    return new Context(new CreditProvenancePort.Checkpoint(new CreditProvenancePort.Scope(UUID.randomUUID(), UUID.randomUUID()),
        "approved", "request", "00-11111111111111111111111111111111-1111111111111111-01"), UUID.randomUUID(), UUID.randomUUID());
  }
}
