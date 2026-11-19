package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/** Contador en memoria para las pruebas del chat: el mismo comportamiento que
 * el persistente (revisa, consume, devuelve), sin base de datos. */
final class QuotaRegistryAllowance implements AgentChatAllowance {
  private final QuotaRegistry quota;

  QuotaRegistryAllowance(QuotaRegistry quotaParam) {
    this.quota = quotaParam;
  }

  @Override
  public void ensureAvailable(UUID courseCohortId, UUID learnerId) {
    quota.ensureAvailable(QuotaRegistry.FUNCTION_AGENT_CHAT, learnerId.toString());
  }

  @Override
  public LocalDate consume(UUID courseCohortId, UUID learnerId) {
    return quota.consume(QuotaRegistry.FUNCTION_AGENT_CHAT, learnerId.toString());
  }

  @Override
  public void release(UUID courseCohortId, UUID learnerId, LocalDate charged) {
    if (charged != null) {
      quota.release(QuotaRegistry.FUNCTION_AGENT_CHAT, learnerId.toString(), charged);
    }
  }

  @Override
  public Usage usage(UUID courseCohortId, UUID learnerId) {
    int limit = quota.getLimit(QuotaRegistry.FUNCTION_AGENT_CHAT, learnerId.toString());
    int remaining = quota.getRemaining(QuotaRegistry.FUNCTION_AGENT_CHAT, learnerId.toString());
    return new Usage(limit, limit - remaining, "DAILY", OffsetDateTime.now(ZoneOffset.UTC).plusDays(1));
  }
}
