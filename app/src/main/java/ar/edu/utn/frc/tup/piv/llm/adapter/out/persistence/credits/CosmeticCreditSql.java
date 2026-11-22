package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.credits;

/** Entradas y usos del saldo cosmético, leídos de datos que ya se guardan.
 * No toca CreditSummarySql ni CourseCreditSql: el modo LEDGER queda intacto. */
final class CosmeticCreditSql {
  /** Un alumno de una cohorte. */
  static final String STUDENT = "course_cohort_id=:course and %s=:student";
  /** Todos los alumnos seleccionados para una página. */
  static final String STUDENTS = "course_cohort_id=:course and %s in (:students)";
  /** Todos los alumnos de una cohorte. */
  static final String COURSE = "course_cohort_id=:course";
  /** Todas las cohortes de la organización del llamador. */
  static final String ORGANIZATION =
      "course_cohort_id in (select course_id from llm.course_organizations where organization_id=:organization)";
  /** Deltas sobre la secuencia completa del alumno, con la misma regla que el
   * historial: las asignaciones del docente no guardan credit_delta_usd. */
  private static final String INFLOW_SQL = """
      select a.id, a.course_cohort_id, a.student_id, a.created_at at, a.source, a.created_by actor,
        coalesce(a.credit_delta_usd, a.allocated_usd - coalesce(lag(a.allocated_usd)
          over(partition by a.course_cohort_id, a.student_id order by a.created_at, a.id), 0)) delta
      from llm.student_ai_allocation a where a.%s
      """;
  /** Un movimiento por turno (mismo request_id): respuesta, clasificador y
   * búsqueda en el material. Incluye Tutor, Agente de código y los turnos
   * identificados del Cuaderno. Un turno con key del alumno no descuenta.
   * Una fila sin precio vigente en ai_model_price no suma. */
  private static final String USAGE_SQL = """
      select l.course_cohort_id, l.user_id student_id, l.domain, min(l.occurred_at) filter(where l.cost_usd is not null) at,
        coalesce(sum(l.cost_usd) filter(where l.priced), 0) cost,
        (array_agg(l.id order by l.occurred_at, l.id) filter(where l.cost_usd is not null))[1] first_call
      from (select c.*, exists(select 1 from llm.ai_model_price p where p.provider=lower(c.provider)
          and p.model=c.model and p.effective_from<=c.occurred_at) priced
        from llm.ai_call_log c where c.%s and c.user_id is not null
          and (c.domain in ('tutor','assistant') or (c.domain='agent' and c.notebook_credit_usage))
          and c.function_key<>'CALIBRATION' and c.occurred_at>=:since) l
      group by l.course_cohort_id, l.user_id, l.domain, coalesce(l.request_id, l.id::text)
      having count(l.cost_usd)>0 and not coalesce(bool_or(l.credential_scope='STUDENT'), false)
      """;

  private CosmeticCreditSql() { }

  /** @param scope STUDENT, COURSE u ORGANIZATION
   * @return entradas del alcance */
  static String inflows(String scope) {
    return INFLOW_SQL.formatted(scope.formatted("student_id"));
  }

  /** @param scope STUDENT, COURSE u ORGANIZATION
   * @return usos agrupados por turno del alcance */
  static String usages(String scope) {
    return USAGE_SQL.formatted(scope.formatted("user_id"));
  }
}
