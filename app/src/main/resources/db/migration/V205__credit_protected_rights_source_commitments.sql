-- A refunded purchased right remains protected. It cannot simultaneously fund
-- another accrued consumption on an unallocated fragment of the same source.
-- Only a derived projection changes; canonical history and funding stay intact.
CREATE OR REPLACE VIEW llm.credit_source_positions AS
WITH totals AS (
  SELECT source_id,sum(funding_usd) funding,
    coalesce(sum(allocated_usd) FILTER(WHERE student_id IS NOT NULL OR cap_id IS NOT NULL),0) assigned,
    coalesce(sum(consumed_usd+consumption_coverage_usd) FILTER(WHERE student_id IS NULL AND cap_id IS NULL),0) course_consumed,
    coalesce(sum(reserved_usd+reservation_coverage_usd) FILTER(WHERE student_id IS NULL AND cap_id IS NULL),0) course_reserved
  FROM llm.credit_lot_positions GROUP BY source_id
), excess AS (
  SELECT source_id,sum(greatest(consumed+reserved+protected_free-allocated,0)) student_excess,
    sum(greatest(consumed+protected_free-allocated,0)) consumption_excess FROM
    (SELECT source_id,student_id,sum(allocated_usd) allocated,sum(consumed_usd+consumption_coverage_usd) consumed,
      sum(reserved_usd+reservation_coverage_usd) reserved,
      coalesce(sum(greatest(allocated_usd-consumed_usd-consumption_coverage_usd-reserved_usd-reservation_coverage_usd,0))
        FILTER(WHERE acquisition IN ('DIRECT_PURCHASE','AUCTION')),0) protected_free
     FROM llm.credit_lot_positions WHERE student_id IS NOT NULL GROUP BY source_id,student_id) accounts GROUP BY source_id
)
SELECT s.id source_id,s.course_cohort_id,s.organization_id,s.kind,s.approval,s.backing,
  coalesce(t.funding,0) funding_usd,coalesce(t.assigned,0) assigned_usd,
  coalesce(t.course_consumed,0) course_consumed_usd,coalesce(t.course_reserved,0) course_reserved_usd,
  coalesce(e.student_excess,0) student_excess_usd,
  coalesce(e.consumption_excess,0) consumption_excess_usd,
  coalesce(t.funding,0)-coalesce(t.assigned,0)-coalesce(t.course_consumed,0)
    -coalesce(e.consumption_excess,0) signed_consumable_usd,
  coalesce(t.funding,0)-coalesce(t.assigned,0)-coalesce(t.course_consumed,0)
    -coalesce(t.course_reserved,0)-coalesce(e.student_excess,0) signed_free_usd
FROM llm.credit_funding_sources s LEFT JOIN totals t ON t.source_id=s.id LEFT JOIN excess e ON e.source_id=s.id;
