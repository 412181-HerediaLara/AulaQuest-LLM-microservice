package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCreditQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.PlatformCreditQuery;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Lecturas autorizadas de cohorte con matrícula y auditoría, sin comandos. */
@Service
public final class CourseCreditReadService {
  /** Recurso de auditoría del resumen de plataforma; no es una cohorte. */
  private static final UUID PLATFORM_RESOURCE = UUID.nameUUIDFromBytes(
      "platform-ai-credits".getBytes(StandardCharsets.UTF_8));
  /** Datos de la cohorte ya autorizada por la frontera HTTP. */
  private final CourseCreditQueryPort queries;
  /** Dueño de la matrícula de cada alumno, no el navegador. */
  private final CourseMembershipPort memberships;
  /** Verificación de selección individual. */
  private final ActiveStudentCheck enrollment;
  /** Auditoría obligatoria. */
  private final AuditLoggingPort auditLog;

  /** @param queriesParam lecturas
   * @param membershipsParam matrícula
   * @param auditParam auditoría */
  public CourseCreditReadService(CourseCreditQueryPort queriesParam, CourseMembershipPort membershipsParam,
      AuditLoggingPort auditParam) {
    queries = queriesParam;
    memberships = membershipsParam;
    enrollment = new ActiveStudentCheck(membershipsParam);
    auditLog = auditParam;
  }

  /** @param query cohorte autorizada
   * @param actor docente o ADMIN
   * @return agregado auditado */
  public CourseCreditReadModel summary(CourseCreditQuery query, CallerIdentity actor) {
    var result = queries.summary(query);
    audit(query, actor);
    return result;
  }

  /** @param query período de toda la plataforma
   * @param actor ADMIN ya autorizado por la frontera HTTP
   * @return agregado de todas las cohortes, auditado antes de exponerlo */
  public CourseCreditReadModel.Platform platformSummary(PlatformCreditQuery query, CallerIdentity actor) {
    var result = queries.platformSummary(query);
    var details = JsonNodeFactory.instance.objectNode()
        .put("from", query.period().from().toString())
        .put("to", query.period().to().toString())
        .put("granularity", query.granularity().wire());
    record("PLATFORM_AI_CREDITS_VIEWED", "platform-ai-budget", PLATFORM_RESOURCE, actor, details.toString());
    return result;
  }

  /** @param query alumno seleccionado
   * @param actor autoridad de cohorte
   * @return cuenta y consumo físico */
  public CourseCreditReadModel.Student student(CourseCreditQuery query, CallerIdentity actor) {
    enrollment.require(query.course(), query.student(), actor);
    var result = queries.student(query);
    audit(query, actor);
    return result;
  }

  /** @param query candidatos registrados, no padrón completo
   * @param actor autoridad de cohorte
   * @return solo alumnos confirmados, conservando avance del cursor */
  public CourseCreditReadModel.Students students(CourseCreditQuery query, CallerIdentity actor) {
    var result = queries.students(query);
    var verified = result.items().stream().filter(row -> memberships.membership(query.course(),
        row.finance().account().student(), actor).isActiveStudent()).toList();
    audit(query, actor);
    return new CourseCreditReadModel.Students(result.asOf(), verified, result.nextCursor(), result.items().size() - verified.size());
  }

  /** @param query cohorte e historial con alumno opcional
   * @param actor autoridad
   * @return hechos financieros sin payload administrativo */
  public CourseCreditReadModel.History history(CourseCreditQuery query, CallerIdentity actor) {
    if (query.student() != null) {
      enrollment.require(query.course(), query.student(), actor);
    }
    var result = queries.history(query);
    audit(query, actor);
    return result;
  }

  private void audit(CourseCreditQuery query, CallerIdentity actor) {
    record("COURSE_AI_CREDITS_VIEWED", "course-ai-budget", query.course(), actor,
        "{\"student_id\":" + (query.student() == null ? "null" : "\"" + query.student() + "\"") + "}");
  }

  private void record(String action, String type, UUID id, CallerIdentity actor, String details) {
    try {
      auditLog.record(action, type, id, actor, details);
    } catch (RuntimeException unavailable) {
      throw new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, unavailable);
    }
  }
}
