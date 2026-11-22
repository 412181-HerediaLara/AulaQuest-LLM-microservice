package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

/** SQL de lectura sobre las fuentes canónicas; no recompone cargos desde
 * tokens. */
final class CreditSummarySql {
  /** Misma asignación y vista del ledger que EconomicAccounts. */
  static final String BALANCE = """
      select coalesce(l.allocated_usd,0) allocated,
        coalesce(u.historical_debit_usd,0) historical, coalesce(u.settled_usd,0) settled,
        coalesce(u.reserved_usd,0) reserved, (u.account_id is not null) opened,
        coalesce(i.status,'UNINITIALIZED') initialization
      from (select cast(:account as uuid) id) s
      left join llm.gateway_economic_account_usage u on u.account_id=s.id
      left join llm.gateway_economic_initializations i on i.account_id=s.id
      left join lateral (select allocated_usd from llm.student_ai_allocation
        where course_cohort_id=:course and student_id=:student order by created_at desc,id desc limit 1) l on true
      """;
  /** Ajustes solo cuando la primera evidencia está ordenada sin ambigüedad. */
  static final String TOTALS = """
      with revisions as (
        select e.*, row_number() over(partition by attempt_id order by created_at,id) rn,
          count(*) over(partition by attempt_id,created_at) peers
        from llm.gateway_economic_entries e where account_id=:account
      ), latest as (select distinct on(attempt_id) * from revisions order by attempt_id,created_at desc,id desc)
      select
        (select coalesce(sum(credit_delta_usd),0) from llm.student_ai_allocation
          where course_cohort_id=:course and student_id=:student
          and source in ('ADMIN_TOP_UP','PROFESSOR_TOP_UP')) top_ups,
        (select case when coalesce(bool_or(rn=1 and peers>1),false) then null
          else -coalesce(sum(delta_usd) filter(where rn>1),0) end from revisions) adjustments,
        (select coalesce(bool_or(cost_quality='ESTIMATED'),false) from latest) estimated,
        (select coalesce(bool_or(cost_quality='PARTIAL'),false) from latest) partial,
        (select count(*) from llm.gateway_economic_attempt_balances b
          join llm.gateway_economic_requests r on r.id=b.request_id join llm.ai_call_log l on l.id=b.attempt_id
          where r.account_id=:account and (b.held_usd>0 or l.input_tokens is null or l.output_tokens is null)) pending
      """;
  /** Subtotales conocidos separados de totales incompletos. */
  static final String MEASURES = """
      count(*) attempts,
        case when count(*) filter(where input_tokens is null)>0 then null else coalesce(sum(input_tokens),0) end input,
        case when count(*) filter(where output_tokens is null)>0 then null else coalesce(sum(output_tokens),0) end output,
        coalesce(sum(input_tokens),0) known_input, coalesce(sum(output_tokens),0) known_output,
        coalesce(bool_or(usage_quality='ESTIMATED'),false) estimates,
        coalesce(bool_or(usage_quality='LEGACY'),false) legacy,
        count(*) filter(where (input_tokens is null)<>(output_tokens is null)) partial,
        count(*) filter(where input_tokens is null and output_tokens is null) unknown,
        count(*) filter(where attempt_state='AUTHORIZED') pending
      """;
  /** Período y dominios que cuenta la estadística propia del alumno. */
  private static final String ASSISTANCE = """
        and function_key<>'CALIBRATION'
        and domain in ('tutor','agent','rag','personalized_challenge')
        and occurred_at>=:from and occurred_at<:until
      """;
  /** Estadística propia por asistencia, conservada para STUDENT. */
  static final String USAGE = "select " + MEASURES
      + " from llm.ai_call_log where course_cohort_id=:course and user_id=:student " + ASSISTANCE;
  /** Misma estadística agrupada por cada alumno de una página. */
  static final String USAGE_BY_STUDENT = "select user_id, " + MEASURES
      + " from llm.ai_call_log where course_cohort_id=:course and user_id in (:students) "
      + ASSISTANCE + " group by user_id";

  private CreditSummarySql() { }
}
