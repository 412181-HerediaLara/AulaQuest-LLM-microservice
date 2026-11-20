package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Slot;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/** Contador en memoria para las pruebas del chat: el mismo comportamiento que
 * el persistente (revisa, consume, devuelve la fila cobrada, por carril), sin
 * base de datos. */
final class QuotaRegistryAllowance implements AgentChatAllowance {
  /** Función del techo antiabuso con la key propia. */
  static final String OWN_KEY = "notebook_student_key";
  /** Techo antiabuso de las pruebas. */
  static final int OWN_KEY_CEILING = 300;

  private final QuotaRegistry quota;

  QuotaRegistryAllowance(QuotaRegistry quotaParam) {
    this.quota = quotaParam;
    quota.registerFunction(OWN_KEY, OWN_KEY_CEILING);
  }

  private static String function(Lane lane) {
    return lane == Lane.STUDENT_KEY ? OWN_KEY : QuotaRegistry.FUNCTION_AGENT_CHAT;
  }

  @Override
  public void ensureAvailable(UUID courseCohortId, UUID learnerId, Lane lane) {
    quota.ensureAvailable(function(lane), learnerId.toString());
  }

  @Override
  public Slot consume(UUID courseCohortId, UUID learnerId, Lane lane) {
    var day = quota.consume(function(lane), learnerId.toString());
    return new Slot(courseCohortId, learnerId, "DAILY", day, lane);
  }

  @Override
  public void release(Slot charged) {
    if (charged != null) {
      quota.release(function(charged.lane()), charged.learnerId().toString(), charged.periodStart());
    }
  }

  @Override
  public Usage usage(UUID courseCohortId, UUID learnerId, Lane lane) {
    int limit = quota.getLimit(function(lane), learnerId.toString());
    int remaining = quota.getRemaining(function(lane), learnerId.toString());
    return new Usage(limit, limit - remaining, "DAILY", OffsetDateTime.now(ZoneOffset.UTC).plusDays(1), lane);
  }
}
