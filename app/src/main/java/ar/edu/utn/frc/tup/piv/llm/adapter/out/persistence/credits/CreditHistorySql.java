package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery.View;

/** UNION de hechos económicos; reservas y auditoría no son asientos de consumo.
 * La última columna, domain, es el dominio funcional que persistió la operación de IA que originó la fila;
 * es nula cuando la fila no proviene de una operación de IA (asignaciones, apertura histórica consolidada). */
final class CreditHistorySql {
  /** Delatas calculados sobre toda la secuencia, antes de período o cursor. */
  private static final String MOVEMENTS = """
      with allocations as (
        select a.*, coalesce(credit_delta_usd, allocated_usd
          -coalesce(lag(allocated_usd) over(order by created_at,id),0)) change
        from llm.student_ai_allocation a where course_cohort_id=:course and student_id=:student
      ), ranked_entries as (
        select e.*, row_number() over(partition by attempt_id order by created_at,id) rn,
          count(*) over(partition by attempt_id,created_at) peers
        from llm.gateway_economic_entries e where account_id=:account
      ), entries as (
        select e.*, max(case when rn=1 then peers else 0 end) over(partition by attempt_id) first_peers
        from ranked_entries e
      )
      select 'allocation:'||id row_id, created_at at,
        case when source='AUTO_INITIAL' then 'INITIAL_ALLOCATION'
          when source in ('ADMIN_TOP_UP','PROFESSOR_TOP_UP') then 'TOP_UP' else 'ALLOCATION' end kind,
        change posted, null::numeric original, null::numeric held, null::timestamptz closed_at,
        'RECORDED' quality, false late, null::uuid attempt_id, null::uuid operation_id,
        source, created_by actor_id, null::text request_id, null::text traceparent,
        null::text reservation_state, null::text domain from allocations
      union all
      select 'entry:'||e.id, e.created_at,
        case when e.first_peers>1 then 'SETTLEMENT' when e.rn=1 then 'CONSUMPTION'
          when e.delta_usd=0 then 'RECONCILIATION' else 'ADJUSTMENT' end,
        -e.delta_usd, null, null, null, e.cost_quality,
        r.closed_at is not null and e.created_at>r.closed_at, e.attempt_id,l.economic_operation_id,
        'PROVIDER_COST_SETTLEMENT',null,r.request_id,r.traceparent,null,l.domain
      from entries e join llm.ai_call_log l on l.id=e.attempt_id
        join llm.gateway_economic_attempt_balances b on b.attempt_id=e.attempt_id
        join llm.gateway_economic_requests r on r.id=b.request_id
      union all
      select 'opening:'||id,created_at,'HISTORICAL_CONSUMPTION',-historical_debit_usd,null,null,null,
        'CONSOLIDATED',false,null,null,'ACCOUNT_OPENING',null,null,null,null,null
      from llm.gateway_economic_accounts where id=:account and historical_debit_usd>0
      union all
      select 'fixed:'||id,updated_at,'CONSUMPTION',-amount_usd,null,null,null,
        'LEGACY_FIXED',false,null,id,'FIXED_OPERATION',null,request_id,traceparent,null,domain
      from llm.gateway_economic_operations where account_id=:account and settlement_mode='FIXED' and state='CONFIRMED'
      """;
  /** Estados actuales, no un journal reconstruido de todas las liberaciones. */
  private static final String RESERVATIONS = """
      select 'request:'||id row_id, created_at at,'REQUEST_ENVELOPE' kind,null::numeric posted,
        initial_reserve_usd original,remaining_reserve_usd held,closed_at,
        'CURRENT_STATE' quality,false late,null::uuid attempt_id,null::uuid operation_id,
        'PROVIDER_COST_REQUEST' source,null::uuid actor_id,request_id,traceparent,
        case when closed_at is null then 'OPEN' else 'CLOSED' end reservation_state,domain
      from llm.gateway_economic_requests where account_id=:account
      union all
      select 'retention:'||b.attempt_id,l.occurred_at,'ATTEMPT_RETENTION',null,
        b.reserved_usd,b.held_usd,null,'CURRENT_STATE',false,b.attempt_id,l.economic_operation_id,
        'PROVIDER_COST_RETENTION',null,r.request_id,r.traceparent,
        case when b.held_usd>0 then 'HELD' else 'NO_RETAINED_BALANCE' end,l.domain
      from llm.gateway_economic_attempt_balances b join llm.gateway_economic_requests r on r.id=b.request_id
        join llm.ai_call_log l on l.id=b.attempt_id where r.account_id=:account
      union all
      select 'fixed-reserve:'||id,created_at,'FIXED_RESERVATION',null,amount_usd,
        case when state in ('HELD','EXPOSED') then amount_usd else 0 end,
        case when state in ('CONFIRMED','RELEASED') then updated_at else null end,
        'CURRENT_STATE',false,null,id,'FIXED_OPERATION',null,request_id,traceparent,state,domain
      from llm.gateway_economic_operations where account_id=:account and settlement_mode='FIXED'
      """;
  /** Solo metadatos de eventos que pertenecen a la cuenta autorizada. */
  private static final String EVENTS = """
      select 'event:'||e.id row_id,e.occurred_at at,e.event_type kind,
        null::numeric posted,null::numeric original,null::numeric held,null::timestamptz closed_at,
        'RECORDED_EVENT' quality,false late,e.attempt_id,e.operation_id,
        'LEDGER_EVENT' source,null::uuid actor_id,o.request_id,o.traceparent,null::text reservation_state,o.domain
      from llm.gateway_economic_events e join llm.gateway_economic_operations o on o.id=e.operation_id
      where o.account_id=:account
      """;

  private CreditHistorySql() { }

  static String select(View view) {
    return switch (view) {
      case MOVEMENTS -> MOVEMENTS;
      case RESERVATIONS -> RESERVATIONS;
      case EVENTS -> EVENTS;
    };
  }
}
