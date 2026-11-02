package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** @param course cohort
 * @param student null for the course account
 * @param reference canonical identity
 * @param amounts canonical financial amounts
 * @param trace original correlation */
record CreditFinancialFact(UUID course, UUID student, Reference reference, Amounts amounts, Trace trace) {
  record Reference(String kind, UUID id, UUID parent, Instant occurredAt) { }

  record Amounts(BigDecimal consumed, BigDecimal reserved) { }

  record Trace(String request, String traceparent) { }
}
