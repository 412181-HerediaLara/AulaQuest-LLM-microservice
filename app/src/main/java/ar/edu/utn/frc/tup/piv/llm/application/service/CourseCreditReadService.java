package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.credits.CourseCreditReadModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCreditQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseCreditRosterQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.PlatformCreditQuery;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** Lecturas autorizadas de cohorte con matrícula y auditoría, sin comandos. */
@Service
public final class CourseCreditReadService {
  /** Recurso de auditoría del resumen de plataforma; no es una cohorte. */
  private static final UUID PLATFORM_RESOURCE = UUID.nameUUIDFromBytes(
      "platform-ai-credits".getBytes(StandardCharsets.UTF_8));
  /** Marcas de acento para buscar nombres con o sin tilde. */
  private static final Pattern ACCENTS = Pattern.compile("\\p{M}");
  /** Padrón de Cursos para el orden y búsqueda de esta consulta. */
  private final CourseRosterPort roster;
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
   * @param auditParam auditoría
   * @param rosterParam padrón de Cursos */
  public CourseCreditReadService(CourseCreditQueryPort queriesParam, CourseMembershipPort membershipsParam,
      AuditLoggingPort auditParam, CourseRosterPort rosterParam) {
    queries = queriesParam;
    memberships = membershipsParam;
    enrollment = new ActiveStudentCheck(membershipsParam);
    auditLog = auditParam;
    roster = rosterParam;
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

  /** @param query cohorte y período autorizados
   * @param page opciones de la tabla
   * @param actor docente o administrador
   * @return alumnos con registros visibles solo si su matrícula está activa */
  public CourseCreditReadModel.RosterPage rosterPage(
      CourseCreditQuery query, CourseCreditRosterQuery page, CallerIdentity actor) {
    var directory = roster.students(query.course(), actor);
    var result = queries.rosterPage(query, page, members(directory, page.search()));
    var verified = result.items().stream().map(row -> {
      if (row.record() != null && !memberships.membership(query.course(), row.id(), actor).isActiveStudent()) {
        return new CourseCreditReadModel.RosterEntry(row.id(), null);
      }
      return row;
    }).toList();
    audit(query, actor);
    return new CourseCreditReadModel.RosterPage(verified, result.total());
  }

  private static List<CourseCreditReadModel.RosterMember> members(
      Map<UUID, CourseRosterPort.Student> directory, String search) {
    Collator spanish = Collator.getInstance(Locale.forLanguageTag("es"));
    String term = foldedName(search);
    var ordered = directory.entrySet().stream()
        .filter(entry -> foldedName(entry.getValue().name()).contains(term))
        .sorted(Map.Entry.<UUID, CourseRosterPort.Student>comparingByValue(
            (left, right) -> spanish.compare(left.name(), right.name())).thenComparing(Map.Entry.comparingByKey()))
        .toList();
    var ranks = new ArrayList<CourseCreditReadModel.RosterMember>();
    for (var entry : ordered) {
      var member = entry.getValue();
      ranks.add(new CourseCreditReadModel.RosterMember(entry.getKey(), member.active(),
          !member.name().isBlank(), ranks.size()));
    }
    return ranks;
  }

  private static String foldedName(String name) {
    return ACCENTS.matcher(Normalizer.normalize(name, Normalizer.Form.NFD)).replaceAll("")
        .toLowerCase(Locale.ROOT);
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
