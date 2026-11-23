package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

/** Compone las consultas canónicas sin crear otra contabilidad. */
final class CourseCreditSql {
  /** Solo identidades financieras históricas de alumnos de esta cohorte. */
  static final String ACCOUNTS = """
      select student_id from llm.student_ai_allocation where course_cohort_id=:course
      union select student_id from llm.gateway_economic_accounts where course_cohort_id=:course and kind='STUDENT'
      """;
  /** Las mismas identidades de todas las cohortes: la cuenta es por cohorte y
   * alumno. */
  static final String PLATFORM_ACCOUNTS = """
      select a.course_cohort_id,a.student_id from llm.student_ai_allocation a
      join llm.course_organizations o on o.course_id=a.course_cohort_id and o.organization_id=:organization
      union select a.course_cohort_id,a.student_id from llm.gateway_economic_accounts a
      join llm.course_organizations o on o.course_id=a.course_cohort_id and o.organization_id=:organization
      where a.kind='STUDENT'
      """;
  /** Incluye consumo atribuible aunque todavía no tenga asignación. */
  static final String CANDIDATES = """
      select student_id, min(created_at) first_seen from (
        select student_id,created_at from llm.student_ai_allocation where course_cohort_id=:course
        union all select student_id,created_at from llm.gateway_economic_accounts
          where course_cohort_id=:course and kind='STUDENT'
        union all select user_id,occurred_at from llm.ai_call_log where course_cohort_id=:course and user_id is not null
          and function_key<>'CALIBRATION'
          and (credential_scope is null or credential_scope not in ('USER','STUDENT')) and not student_key_turn
      ) candidates group by student_id
      """;
  /** Agrega USD antes de convertir; no compensa deudas de alumnos distintos. */
  private static final String AGGREGATES = """
      select count(*) accounts,coalesce(sum(allocated),0) allocated,coalesce(sum(historical),0) historical,
        coalesce(sum(settled),0) settled,coalesce(sum(reserved),0) reserved,
        coalesce(sum(greatest(historical+settled-allocated,0)),0) debt,
        coalesce(sum(greatest(historical+settled+reserved-allocated,0)),0) shortfall,
        coalesce(sum(top_ups),0) top_ups,
        case when coalesce(bool_or(adjustments is null),false) then null else coalesce(sum(adjustments),0) end adjustments,
        coalesce(bool_or(estimated),false) estimated,coalesce(bool_or(partial),false) partial,coalesce(sum(pending),0) pending
      from (
      """;
  /** Totales de la cohorte. */
  static final String TOTALS = AGGREGATES + balances(ACCOUNTS, ":course") + ") scoped";
  /** Totales de todas las cohortes, con las mismas reglas que una sola. */
  static final String PLATFORM_TOTALS = AGGREGATES + balances(PLATFORM_ACCOUNTS, "candidate.course_cohort_id") + ") scoped";
  /** Estadística dinámica, incluidas keys USER, sin lista cerrada de dominios.
   */
  static final String PHYSICAL = activity("""
      course_cohort_id=:course and occurred_at>=:from and occurred_at<:until
          and (cast(:student as uuid) is null or user_id=:student)""");
  /** Actividad física por alumno de una página, con las mismas dimensiones. */
  static final String PHYSICAL_BY_STUDENT = activity("""
      course_cohort_id=:course and occurred_at>=:from and occurred_at<:until
        and user_id in (:students)""", "user_id, ");
  /** Toda la actividad del período, también la que no es de ninguna cohorte. */
  static final String PLATFORM_PHYSICAL = activity("organization_id=:organization and occurred_at>=:from and occurred_at<:until");

  /** Actividad de la organización sin cohorte. */
  static final String PLATFORM_WITHOUT_COHORT = activity(
      "organization_id=:organization and occurred_at>=:from and occurred_at<:until and course_cohort_id is null");

  private CourseCreditSql() { }

  private static String balances(String accounts, String course) {
    String balance = CreditSummarySql.BALANCE.replace(":account", "financial.id")
        .replace(":student", "candidate.student_id").replace(":course", course);
    String totals = CreditSummarySql.TOTALS.replace(":account", "financial.id")
        .replace(":student", "candidate.student_id").replace(":course", course);
    return "select b.*,t.* from (" + accounts + ") candidate left join llm.gateway_economic_accounts financial"
        + " on financial.course_cohort_id=" + course + " and financial.student_id=candidate.student_id"
        + " and financial.kind='STUDENT' cross join lateral (" + balance + ") b cross join lateral (" + totals + ") t";
  }

  private static String activity(String filter) {
    return activity(filter, "");
  }

  private static String activity(String filter, String studentPrefix) {
    return """
        with observed as (select l.*,date_trunc(:granularity,occurred_at at time zone 'UTC')::date period_start
          from llm.ai_call_log l where\s""" + filter + """
        )
        select\s""" + studentPrefix + """
        case when grouping(domain)=0 then 'DOMAIN' when grouping(period_start)=0 then 'PERIOD' else 'TOTAL' end dimension,
          domain,period_start,
        """ + CreditSummarySql.MEASURES + """
          ,case when count(*) filter(where cost_usd is null)>0 then null else coalesce(sum(cost_usd),0) end cost,
          coalesce(sum(cost_usd),0) known_cost, count(*) filter(where usage_quality='REPORTED') reported,
          count(*) filter(where cost_quality='ESTIMATED') estimated_costs,
          count(*) filter(where cost_usd is null) unknown_costs
        from observed group by\s""" + studentPrefix + """
        grouping sets((),(domain),(period_start)) order by\s""" + studentPrefix + "dimension,domain,period_start";
  }
}
