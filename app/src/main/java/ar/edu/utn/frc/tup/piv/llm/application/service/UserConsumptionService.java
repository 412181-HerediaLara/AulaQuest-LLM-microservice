package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CoursePool;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumptionPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionRole;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumptionResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.UserConsumptionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Consumo y dinero por profesor y por alumno, solo para el administrador.
 * Devuelve solo UUID y cifras: nunca nombres ni contenido. */
@Service
public class UserConsumptionService {
  /** Bolsa de un curso que nunca tuvo total ni asignaciones. */
  private static final CoursePool EMPTY_POOL = new CoursePool(BigDecimal.ZERO, BigDecimal.ZERO);

  /** Lecturas agregadas del registro de llamadas y de las asignaciones. */
  private final AiConsumptionQueryPort queries;
  /** Bolsa de cada curso. */
  private final CourseBudgetPort budgets;
  /** Bitacora de auditoria ya existente. */
  private final UserConsumptionAuditPort auditLog;
  /** Arma el detalle JSON de la auditoria. */
  private final ObjectMapper mapper;
  /** Rol real de usuario/cohorte, propiedad de Cursos. */
  private final CourseMembershipPort memberships;
  /** Si la vista esta publicada; apagada hasta firmar la privacidad. */
  private final boolean enabled;

  /** @param queriesParam lecturas agregadas del registro de llamadas
   * @param budgetsParam bolsa de cada curso
   * @param auditParam bitacora de auditoria
   * @param mapperParam serializador JSON
   * @param membershipsParam fuente de rol real de Cursos
   * @param enabledParam si la vista por usuario esta publicada */
  public UserConsumptionService(
      AiConsumptionQueryPort queriesParam,
      CourseBudgetPort budgetsParam,
      UserConsumptionAuditPort auditParam,
      ObjectMapper mapperParam,
      CourseMembershipPort membershipsParam,
      @Value("${llm.consumption.user-view-enabled:false}") boolean enabledParam) {
    this.queries = queriesParam;
    this.budgets = budgetsParam;
    this.auditLog = auditParam;
    this.mapper = mapperParam;
    this.memberships = membershipsParam;
    this.enabled = enabledParam;
  }

  /** Audita la consulta antes de leer: sin auditoria no se devuelven datos.
   * @param query rol, curso opcional y pagina ya validados
   * @param actor administrador que consulta
   * @return la pagina de usuarios y la bolsa de cada curso que aparece
   * @throws CodedException 404 si la vista no esta publicada */
  public UserConsumptionResult users(UserQuery query, CallerIdentity actor) {
    if (!enabled) {
      // Muestra UUID de alumnos: no se publica hasta firmar la decision de
      // privacidad (docs/registro/2026-10-10-decision-vista-por-usuario...).
      throw new CodedException(
          CatalogCodes.LLM_CONSUMPTION_VIEW_DISABLED,
          "La vista de consumo por usuario no esta habilitada");
    }
    audit(query, actor);
    Map<UserCourse, ConsumptionRole> roles = new HashMap<>();
    List<UserConsumption> matching = queries.userCandidates(query).stream()
        .filter(item -> matches(item, query.role(), actor, roles))
        .toList();
    List<UserConsumption> items = matching.stream().skip(query.offset()).limit(query.size()).toList();
    UserConsumptionPage page = new UserConsumptionPage(items, matching.size());
    Map<UUID, CoursePool> pools = new LinkedHashMap<>();
    page.items().forEach(item -> pools.put(item.courseCohortId(), EMPTY_POOL));
    if (!pools.isEmpty()) {
      Map<UUID, CoursePool> found = budgets.poolsOf(pools.keySet());
      pools.replaceAll((course, empty) -> found.getOrDefault(course, empty));
    }
    return new UserConsumptionResult(page, pools);
  }

  /** Identidad de una membresía, independiente del dominio del consumo.
   * @param user usuario
   * @param course cohorte */
  private record UserCourse(UUID user, UUID course) { }

  private boolean matches(UserConsumption item, ConsumptionRole expected, CallerIdentity actor,
      Map<UserCourse, ConsumptionRole> roles) {
    UserCourse key = new UserCourse(item.userId(), item.courseCohortId());
    if (!roles.containsKey(key)) {
      var membership = memberships.membership(key.course(), key.user(), actor);
      roles.put(key, roleOf(membership));
    }
    return expected == roles.get(key);
  }

  private static ConsumptionRole roleOf(CourseMembershipPort.Membership membership) {
    if (membership == null || membership.role() == null) {
      return null;
    }
    // Identidad, no permiso de acceso: también conserva el consumo histórico.
    return switch (membership.role().trim().toUpperCase(Locale.ROOT)) {
      case "STUDENT", "ALUMNO" -> ConsumptionRole.STUDENT;
      case "TEACHER", "DOCENTE", "PROFESSOR", "GESTOR", "PROFESSOR_READ_ONLY" -> ConsumptionRole.PROFESSOR;
      default -> null;
    };
  }

  private void audit(UserQuery query, CallerIdentity actor) {
    ObjectNode filters =
        mapper
            .createObjectNode()
            .put("role", query.role().name())
            .put("include_non_ai", query.includeNonAi())
            .put("page", query.page())
            .put("size", query.size());
    filters.put(
        "course_cohort_id",
        query.courseCohortId() == null ? null : query.courseCohortId().toString());
    auditLog.record(
        "consumption.users.queried",
        "ai-consumption-users",
        UUID.randomUUID(),
        actor,
        filters.toString());
  }
}
