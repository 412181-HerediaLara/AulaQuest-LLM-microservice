-- name: buyer-order
select o.id,o.course_cohort_id,o.cap_id,o.student_id,o.amount_usd,o.state,o.version,
          case when o.state='DELIVERED' then o.amount_usd else 0 end delivered,
          case when d.kind='WITHDRAWN_AFTER_DELIVERY' then o.amount_usd else 0 end withdrawn,
          coalesce(sum(p.consumed_usd+p.consumption_coverage_usd),0) applied,
          coalesce(sum(p.reserved_usd+p.reservation_coverage_usd),0) reserved,
          coalesce(sum(greatest(p.allocated_usd-p.consumed_usd-p.consumption_coverage_usd
            -p.reserved_usd-p.reservation_coverage_usd,0)),0) remaining,
          coalesce(bool_or(p.allocated_usd>0 and (s.backing<>'ACTIVE' or s.approval<>'APPROVED')),false) restricted
        from llm.credit_market_orders o
        left join llm.credit_market_order_dispositions d on d.order_id=o.id
        left join lateral (
          select l.source_id,
            coalesce(sum(x.delta_usd) filter (where x.dimension='ALLOCATION'),0) allocated_usd,
            coalesce(sum(x.delta_usd) filter (where x.dimension='CONSUMPTION'),0) consumed_usd,
            coalesce(sum(x.delta_usd) filter (where x.dimension='RESERVATION'),0) reserved_usd,
            coalesce(sum(x.delta_usd) filter (where x.dimension='CONSUMPTION_COVERAGE'),0) consumption_coverage_usd,
            coalesce(sum(x.delta_usd) filter (where x.dimension='RESERVATION_COVERAGE'),0) reservation_coverage_usd
          from llm.credit_lots l
          left join llm.credit_postings x on x.lot_id=l.id
          where l.course_cohort_id=o.course_cohort_id and l.student_id=o.student_id and l.order_id=o.id
          group by l.id
        ) p on true
        left join llm.credit_funding_sources s on s.id=p.source_id
        where o.organization_id=? and o.caller_service=? and o.order_reference=?
        group by o.id,d.kind
        ;

-- name: global
with positions as materialized (
 select l.id,l.course_cohort_id,l.student_id,l.order_id,l.source_id,
 coalesce(sum(x.delta_usd) filter(where x.dimension='ALLOCATION'),0) allocated,
 coalesce(sum(x.delta_usd) filter(where x.dimension='CONSUMPTION'),0) consumed,
 coalesce(sum(x.delta_usd) filter(where x.dimension='RESERVATION'),0) reserved,
 coalesce(sum(x.delta_usd) filter(where x.dimension='CONSUMPTION_COVERAGE'),0) consumption_coverage,
 coalesce(sum(x.delta_usd) filter(where x.dimension='RESERVATION_COVERAGE'),0) reservation_coverage
 from llm.credit_lots l left join llm.credit_postings x on x.lot_id=l.id group by l.id
 ) select o.id,o.course_cohort_id,o.cap_id,o.student_id,o.amount_usd,o.state,o.version,
 coalesce(sum(p.allocated),0),coalesce(sum(p.consumed+p.consumption_coverage),0),
 coalesce(sum(p.reserved+p.reservation_coverage),0),
 coalesce(sum(greatest(p.allocated-p.consumed-p.consumption_coverage-p.reserved-p.reservation_coverage,0)),0),
 coalesce(bool_or(p.allocated>0 and (s.backing<>'ACTIVE' or s.approval<>'APPROVED')),false)
 from llm.credit_market_orders o left join positions p on p.course_cohort_id=o.course_cohort_id
 and p.student_id=o.student_id and p.order_id=o.id
 left join llm.credit_funding_sources s on s.id=p.source_id
 where o.organization_id=? and o.caller_service=? and o.order_reference=? group by o.id;
