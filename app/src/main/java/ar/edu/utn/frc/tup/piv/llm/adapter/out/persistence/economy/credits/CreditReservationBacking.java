package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditLotAllocator;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Preserves exposed obligations and acquired rights. */
final class CreditReservationBacking {
  /** Reservation dimension. */
  private static final String RESERVATION = "RESERVATION";
  /** Existing transaction's database. */
  private final JdbcTemplate jdbc;
  /** Canonical references. */
  private final CreditFactStore facts;
  /** Financial positions. */
  private final CreditLotPositions positions;

  CreditReservationBacking(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
    facts = new CreditFactStore(jdbc);
    positions = new CreditLotPositions(jdbc);
  }

  void reconcile(UUID course, UUID student) {
    if (student == null) {
      return;
    }
    for (var fact : facts.reserved(course, student)) {
      reconcileFact(fact);
    }
  }

  private void reconcileFact(CreditFinancialFact fact) {
    UUID course = fact.course();
    UUID student = fact.student();
    var recording = new CreditRecording(jdbc, course, "credits.reservation.backing",
        fact.trace().request(), fact.trace().traceparent());
    restoreOwned(recording, fact);
    for (var segment : facts.segments(fact, RESERVATION, false)) {
        BigDecimal uncovered = segment.remaining().min(positions.uncoveredReserve(segment.lot()));
        if (uncovered.signum() == 0) {
          continue;
        }
        for (var fragment : CreditLotAllocator.reserve(positions.student(course, student),
            uncovered.min(positions.available(positions.student(course, student))))) {
          facts.cover(recording, fact, RESERVATION, segment, fragment.lotId(), fragment.amountUsd());
          uncovered = uncovered.subtract(fragment.amountUsd());
        }
        if (uncovered.signum() == 0) {
          continue;
        }
        reback(recording, fact, segment, uncovered);
    }
  }

  private void reback(CreditRecording recording, CreditFinancialFact fact, CreditFactStore.Segment segment, BigDecimal uncovered) {
        UUID course = fact.course();
        UUID student = fact.student();
        BigDecimal deficit = positions.sourceFree(segment.lot()).negate().max(BigDecimal.ZERO).min(uncovered);
        BigDecimal retained = uncovered.subtract(deficit);
        if (!positions.loan(segment.lot()) && retained.signum() > 0) {
          UUID loan = positions.debt(course, student, positions.root(segment.lot()));
          facts.cover(recording, fact, RESERVATION, segment, loan, retained);
        }
        if (deficit.signum() > 0) {
          BigDecimal moved = BigDecimal.ZERO;
          var roots = positions.course(course);
          for (var fragment : CreditLotAllocator.reserve(roots, deficit.min(positions.available(roots)))) {
            UUID loan = positions.debt(course, student, fragment.lotId());
            facts.cover(recording, fact, RESERVATION, segment, loan, fragment.amountUsd());
            moved = moved.add(fragment.amountUsd());
          }
          BigDecimal unsupported = deficit.subtract(moved);
          UUID legacy = positions.legacy(course, student);
          if (unsupported.signum() > 0 && !legacy.equals(segment.lot())) {
            facts.cover(recording, fact, RESERVATION, segment, legacy, unsupported);
          }
        }
  }

  private void restoreOwned(CreditRecording recording, CreditFinancialFact fact) {
    for (var segment : facts.segments(fact, RESERVATION, false)) {
      if (segment.covered() && !segment.originalLot().equals(segment.lot()) && positions.active(segment.originalLot())) {
        BigDecimal amount = segment.remaining().min(positions.ownedFree(segment.originalLot()));
        if (amount.signum() > 0) {
          facts.cover(recording, fact, RESERVATION, segment, segment.originalLot(), amount);
        }
      }
    }
  }

}
