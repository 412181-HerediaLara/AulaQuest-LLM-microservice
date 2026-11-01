-- Kept apart from V204 so its lock is short and isolated: SHARE on student_ai_allocation blocks only
-- allocation writes (not reads nor inference tables) during one scan. No MARKET_PURCHASE row exists
-- yet. CREATE INDEX CONCURRENTLY is not used: with Flyway's default transactional advisory lock
-- (postgresql.transactional.lock=true) it waits forever on the migrator's own open transaction.
-- Switching to CONCURRENTLY requires the service owner to approve transactional.lock=false.
CREATE UNIQUE INDEX credit_market_allocation_once ON llm.student_ai_allocation(idempotency_key,actor_service)
  WHERE source='MARKET_PURCHASE';
