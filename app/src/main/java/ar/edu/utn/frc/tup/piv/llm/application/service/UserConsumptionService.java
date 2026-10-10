package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CoursePool;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumptionPage;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumptionResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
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
  private final AuditRepository auditLog;
  /** Arma el detalle JSON de la auditoria. */
  private final ObjectMapper mapper;

  /** @param queriesParam lecturas agregadas del registro de llamadas
   * @param budgetsParam bolsa de cada curso
   * @param auditParam bitacora de auditoria
   * @param mapperParam serializador JSON */
  public UserConsumptionService(
      AiConsumptionQueryPort queriesParam,
      CourseBudgetPort budgetsParam,
      AuditRepository auditParam,
      ObjectMapper mapperParam) {
    this.queries = queriesParam;
    this.budgets = budgetsParam;
    this.auditLog = auditParam;
    this.mapper = mapperParam;
  }

  /** Audita la consulta antes de leer: sin auditoria no se devuelven datos.
   * @param query rol, curso opcional y pagina ya validados
   * @param actor administrador que consulta
   * @return la pagina de usuarios y la bolsa de cada curso que aparece */
  public UserConsumptionResult users(UserQuery query, CallerIdentity actor) {
    audit(query, actor);
    UserConsumptionPage page = queries.users(query);
    Map<UUID, CoursePool> pools = new LinkedHashMap<>();
    page.items().forEach(item -> pools.put(item.courseCohortId(), EMPTY_POOL));
    if (!pools.isEmpty()) {
      Map<UUID, CoursePool> found = budgets.poolsOf(pools.keySet());
      pools.replaceAll((course, empty) -> found.getOrDefault(course, empty));
    }
    return new UserConsumptionResult(page, pools);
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
