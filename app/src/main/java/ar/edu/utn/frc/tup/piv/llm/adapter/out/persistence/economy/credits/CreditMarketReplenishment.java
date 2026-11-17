package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MarketCapacityPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException;
import ar.edu.utn.frc.tup.piv.llm.application.service.credits.market.MarketChannelException.Code;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditLotAllocator;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

// Same accounting as the initial provisioning: new cap lots split from the
// cohort's usable sources, posted as ALLOCATION. Deliveries already moved
// their allocation out of the cap, so nothing delivered counts twice. Orders,
// package and offer are never touched. It runs in the journal transaction,
// under the cohort lock reservations, deliveries, closures and backing
// changes take; a rejection rolls back the command row too: no trace.
/** Positive, versioned increment of one OPEN direct pool (B8). */
final class CreditMarketReplenishment {
  /** Durable operation; one command per replenishment identity. */
  static final String OPERATION = "market.cap.replenish";
  /** Only an open pool sells, so only an open pool is replenished. */
  private static final String OPEN = "OPEN";
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** Human command identity and audit. */
  private final CreditCommandJournal journal;
  /** Source positions. */
  private final CreditLotPositions positions;

  CreditMarketReplenishment(JdbcTemplate jdbcParam, CreditCommandJournal journalParam) {
    jdbc = jdbcParam;
    journal = journalParam;
    positions = new CreditLotPositions(jdbcParam);
  }

  MarketCapacityPort.Replenished replenish(MarketCapacityPort.Replenishment request) {
    BigDecimal amount = request.amountUsd();
    var terms = Map.of("cap", request.cap().toString(), "offer", request.offerReference(),
        "package_credits", Long.toString(request.packageCredits()),
        "packages", Long.toString(request.additionalPackages()), "version", Long.toString(request.expectedVersion()));
    UUID command = journal.execute(request.context(), request.caller(), OPERATION, terms, id -> apply(request, amount, id));
    return new MarketCapacityPort.Replenished(command, request.cap(), request.expectedVersion() + 1, amount);
  }

  private void apply(MarketCapacityPort.Replenishment request, BigDecimal amount, UUID command) {
    var scope = request.context().checkpoint().scope();
    UUID course = scope.courseCohortId();
    jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?::text,0))", Object.class, course);
    if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_economy_cohorts"
        + " where course_cohort_id=? and organization_id=? and mode='MANAGED' and transition_reference is not null)",
        Boolean.class, course, scope.organizationId()))) {
      throw new MarketChannelException(Code.CONTEXT_NOT_FOUND);
    }
    var rows = jdbc.queryForList("select offer_reference,kind,state,version,package_credits from llm.credit_market_caps"
        + " where id=? and organization_id=? and course_cohort_id=? for update",
        request.cap(), scope.organizationId(), course);
    if (rows.isEmpty() || !"DIRECT".equals(rows.getFirst().get("kind"))) {
      throw new MarketChannelException(Code.CAPACITY_POOL_NOT_FOUND);
    }
    requireTerms(request, rows.getFirst());
    BigDecimal usable = positions.courseAvailable(course);
    if (usable.compareTo(amount) < 0) {
      throw new MarketChannelException(usable.add(restricted(course)).compareTo(amount) >= 0
          ? Code.COHORT_CAPACITY_RESTRICTED : Code.INSUFFICIENT_COHORT_CAPACITY);
    }
    for (var fragment : CreditLotAllocator.reserve(positions.course(course), amount)) {
      UUID lot = UUID.randomUUID();
      jdbc.update("insert into llm.credit_lots(id,course_cohort_id,source_id,parent_id,cap_id,acquisition,fifo_at)"
          + " select ?,course_cohort_id,source_id,id,?,'FREE',fifo_at from llm.credit_lots where id=?",
          lot, request.cap(), fragment.lotId());
      journal.post(command, course, lot, "ALLOCATION", fragment.amountUsd(), request.cap());
    }
    jdbc.update("update llm.credit_market_caps set version=version+1 where id=?", request.cap());
  }

  // Order of checks: identity of the offer, package, then lifecycle and version,
  // so a stale caller of a closed pool learns that it is closed.
  private static void requireTerms(MarketCapacityPort.Replenishment request, Map<String, Object> pool) {
    if (!request.offerReference().equals(pool.get("offer_reference"))) {
      throw new MarketChannelException(Code.OFFER_MISMATCH);
    }
    Object size = pool.get("package_credits");
    if (size == null) {
      throw new MarketChannelException(Code.PACKAGE_NOT_CONFIGURED);
    }
    if (((Number) size).longValue() != request.packageCredits()) {
      throw new MarketChannelException(Code.PACKAGE_MISMATCH);
    }
    if (!OPEN.equals(pool.get("state"))) {
      throw new MarketChannelException(Code.CAPACITY_POOL_CLOSED);
    }
    if (((Number) pool.get("version")).longValue() != request.expectedVersion()) {
      throw new MarketChannelException(Code.CAPACITY_POOL_VERSION_CONFLICT);
    }
  }

  // Approved capacity that exists but cannot back a sale right now.
  private BigDecimal restricted(UUID course) {
    return jdbc.queryForObject("select coalesce(sum(greatest(signed_free_usd,0)),0) from llm.credit_source_positions"
        + " where course_cohort_id=? and approval='APPROVED' and backing in ('FROZEN','REVIEW_REQUIRED')",
        BigDecimal.class, course);
  }
}
