package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditCallQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.CreditPresentationPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditCallQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CreditHistoryQuery;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Autorización propia antes de JDBC y auditoría ADMIN antes de exponer resultados. */
@Service
public final class CreditReadService {
  /** Recurso de auditoría del listado; no es identidad de usuario. */
  private static final UUID CALLS_RESOURCE = UUID.nameUUIDFromBytes("credit-physical-calls".getBytes(StandardCharsets.UTF_8));
  /** Identidad estable de la política consultada, no de una cuenta o persona. */
  private static final UUID POLICY_RESOURCE = UUID.nameUUIDFromBytes(
      ("credit-policy:" + CreditPresentationPolicy.VERSION).getBytes(StandardCharsets.UTF_8));
  /** Lectura canónica. */
  private final CreditQueryPort queries;
  /** Lectura física. */
  private final CreditCallQueryPort calls;
  /** Autoridad externa de membresía. */
  private final ActiveStudentCheck students;
  /** Auditoría de información personal administrativa. */
  private final AuditLoggingPort audit;
  /** Organización de quien consulta. */
  private final OrganizationScopeContext organizations;
  /** Dueño de cada curso. */
  private final CourseOrganizationQueryPort courses;

  /** @param queriesParam lecturas financieras
   * @param callsParam lecturas físicas
   * @param memberships autoridad de Courses
   * @param auditParam auditoría
   * @param organizationsParam organización de quien consulta
   * @param coursesParam dueño de cada curso */
  public CreditReadService(CreditQueryPort queriesParam, CreditCallQueryPort callsParam,
      CourseMembershipPort memberships, AuditLoggingPort auditParam, OrganizationScopeContext organizationsParam,
      CourseOrganizationQueryPort coursesParam) {
    queries = queriesParam;
    calls = callsParam;
    students = new ActiveStudentCheck(memberships);
    audit = auditParam;
    organizations = organizationsParam;
    courses = coursesParam;
  }

  /** @param course cohorte
   * @param actor alumno autenticado
   * @param period solo estadísticas físicas
   * @return lectura propia sin conceder crédito */
  public CreditReadModel.Summary mine(UUID course, CallerIdentity actor, ConsumptionFilter period) {
    students.require(course, actor.delegatedUserId(), actor);
    return queries.summary(new CreditReadModel.Account(course, actor.delegatedUserId()), period);
  }

  /** @param query consulta propia construida por el servidor
   * @param actor identidad propia
   * @return historial */
  public CreditReadModel.History myHistory(CreditHistoryQuery query, CallerIdentity actor) {
    if (!query.student().equals(actor.delegatedUserId()) || query.view() == CreditHistoryQuery.View.EVENTS) {
      throw new EconomicFailure(EconomicFailure.Reason.INVALID_EVIDENCE);
    }
    students.require(query.course(), actor.delegatedUserId(), actor);
    return queries.history(query);
  }

  /** Audita antes de construir o exponer la política constante.
   * @param actor autoridad ADMIN ya validada */
  public void auditAdministrativePolicy(CallerIdentity actor) {
    record("AI_CREDIT_POLICY_VIEWED", "ai-credit-policy", POLICY_RESOURCE, actor,
        "{\"policy_version\":\"" + CreditPresentationPolicy.VERSION + "\"}");
  }

  /** @param account cuenta de lectura autorizada ADMIN
   * @param period período físico
   * @param actor autoridad ya validada
   * @return snapshot auditado */
  public CreditReadModel.Summary administrative(CreditReadModel.Account account, ConsumptionFilter period, CallerIdentity actor) {
    requireOwnCourse(account.course());
    var result = queries.summary(account, period);
    auditAccount(account, actor, "AI_CREDITS_VIEWED");
    return result;
  }

  /** @param query cuenta autorizada ADMIN
   * @param actor autoridad
   * @return página auditada */
  public CreditReadModel.History administrativeHistory(CreditHistoryQuery query, CallerIdentity actor) {
    requireOwnCourse(query.course());
    var result = queries.history(query);
    auditAccount(new CreditReadModel.Account(query.course(), query.student()), actor, "AI_CREDIT_HISTORY_VIEWED");
    return result;
  }

  /** @param query filtros allowlisted
   * @param actor autoridad ADMIN
   * @return hechos auditados */
  public CreditReadModel.Calls administrativeCalls(CreditCallQuery query, CallerIdentity actor) {
    var result = calls.calls(query);
    record("AI_CREDIT_CALLS_VIEWED", "ai-physical-calls", CALLS_RESOURCE, actor,
        "{\"filter_count\":" + query.filters().size() + "}");
    return result;
  }

  // El curso llega por query: uno de otra organización responde el mismo 404
  // que uno inexistente, antes de leer nada.
  private void requireOwnCourse(UUID course) {
    UUID caller = organizations.organizationFilter();
    if (!courses.find(course).map(caller::equals).orElse(false)) {
      throw new OrganizationScopeUnavailableException();
    }
  }

  private void auditAccount(CreditReadModel.Account account, CallerIdentity actor, String action) {
    UUID id = new EconomicAccount(EconomicAccount.Kind.STUDENT, account.course(), account.student()).id();
    record(action, "student-ai-budget", id, actor,
        "{\"course_cohort_id\":\"" + account.course() + "\",\"student_id\":\"" + account.student() + "\"}");
  }

  private void record(String action, String type, UUID id, CallerIdentity actor, String details) {
    try {
      audit.record(action, type, id, actor, details);
    } catch (RuntimeException unavailable) {
      throw new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, unavailable);
    }
  }
}
