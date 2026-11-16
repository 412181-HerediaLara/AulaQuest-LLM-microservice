package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** La columna {@code routing_reason} de M2 guarda por dónde salió la llamada. */
class AiCallLogRoutingReasonIT extends AbstractIntegrationIT {
  @Autowired private AiCallLogPort log;
  @Autowired private JdbcTemplate jdbc;

  private static AiCallEntry entry(UUID user, RoutingReason reason) {
    return new AiCallEntry(Instant.now(),
        new AiCallEntry.Call(ModelFunction.TUTOR, "fake", "m", null, null, null, reason),
        new AiCallAttribution(AiCallDomain.TUTOR, null, user), null,
        new AiCallEntry.Measure(1, 1, BigDecimal.ZERO, 1, "OK", 1), AiCallEntry.Trace.NONE);
  }

  @ParameterizedTest
  @EnumSource(RoutingReason.class)
  void eachReasonIsPersisted(RoutingReason reason) {
    UUID user = UUID.randomUUID();
    log.save(entry(user, reason));

    assertThat(jdbc.queryForObject("select routing_reason from llm.ai_call_log where user_id = ?", String.class, user))
        .isEqualTo(reason.name());
  }

  @Test
  void aCallWithoutReasonKeepsTheColumnNull() {
    UUID user = UUID.randomUUID();
    log.save(entry(user, null));

    assertThat(jdbc.queryForObject("select routing_reason from llm.ai_call_log where user_id = ?", String.class, user))
        .isNull();
  }
}
