package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CoursePool;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumptionPage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionRole;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumptionResult;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.UserConsumptionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionOrder;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.text.Collator;
import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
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
  /** Rol real de cada participante, por cohorte y en paralelo, de Cursos. */
  private final CohortRosterLookup roster;
  /** Si la vista esta publicada; apagada hasta firmar la privacidad. */
  private final boolean enabled;

  /** @param queriesParam lecturas agregadas del registro de llamadas
   * @param budgetsParam bolsa de cada curso
   * @param auditParam bitacora de auditoria
   * @param mapperParam serializador JSON
   * @param rosterParam roles reales de cada cohorte, de Cursos
   * @param enabledParam si la vista por usuario esta publicada */
  public UserConsumptionService(
      AiConsumptionQueryPort queriesParam,
      CourseBudgetPort budgetsParam,
      UserConsumptionAuditPort auditParam,
      ObjectMapper mapperParam,
      CourseRosterPort rosterParam,
      @Value("${llm.consumption.user-view-enabled:false}") boolean enabledParam) {
    this.queries = queriesParam;
    this.budgets = budgetsParam;
    this.auditLog = auditParam;
    this.mapper = mapperParam;
    this.roster = new CohortRosterLookup(rosterParam);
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
    // Una lectura del roster por cohorte, no una consulta por usuario: el rol
    // se resuelve antes de contar y paginar porque define la pestaña.
    Map<UUID, List<UUID>> eligible = new HashMap<>();
    List<UUID> candidates = queries.userCandidateCourses(query);
    boolean orderByUser = query.order().column() == ConsumptionOrder.Column.USER;
    Map<UUID, CourseRosterPort.ReportDirectory> directories = orderByUser ? roster.directories(candidates, actor) : Map.of();
    Map<UUID, Map<UUID, String>> rolesByCourse = orderByUser ? directories.entrySet().stream()
        .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().roles()))
        : roster.rolesOf(candidates, actor);
    rolesByCourse.forEach((course, roles) -> {
      List<UUID> members = roles.entrySet().stream()
          .filter(member -> query.role() == roleOf(member.getValue()))
          .map(Map.Entry::getKey).toList();
      if (!members.isEmpty()) {
        eligible.put(course, members);
      }
    });
    var ranks = orderByUser ? alphabeticRanks(userNames(eligible, candidates, directories))
        : courseRanks(query, eligible, actor);
    UserConsumptionPage page = queries.userPage(query, eligible, ranks);
    Map<UUID, CoursePool> pools = new LinkedHashMap<>();
    page.items().forEach(item -> pools.put(item.courseCohortId(), EMPTY_POOL));
    if (!query.groupByCourse() && !pools.isEmpty()) {
      Map<UUID, CoursePool> found = budgets.poolsOf(pools.keySet());
      pools.replaceAll((course, empty) -> found.getOrDefault(course, empty));
    }
    return new UserConsumptionResult(page, pools);
  }

  private Map<UUID, Integer> courseRanks(
      UserQuery query, Map<UUID, List<UUID>> eligible, CallerIdentity actor) {
    return query.order().column() == ConsumptionOrder.Column.COURSE
        ? alphabeticRanks(roster.courseNames(eligible.keySet(), actor)) : Map.of();
  }

  private static Map<UUID, String> userNames(Map<UUID, List<UUID>> eligible, List<UUID> courses,
      Map<UUID, CourseRosterPort.ReportDirectory> directories) {
    Map<UUID, String> labels = new HashMap<>();
    for (UUID course : courses) {
      if (!eligible.containsKey(course)) {
        continue;
      }
      var names = directories.get(course).names();
      for (UUID user : eligible.get(course)) {
        String label = names.get(user);
        if (label != null && !label.isBlank()) {
          labels.putIfAbsent(user, label);
        }
      }
    }
    return labels;
  }

  private static Map<UUID, Integer> alphabeticRanks(Map<UUID, String> labels) {
    Collator spanish = Collator.getInstance(Locale.forLanguageTag("es"));
    List<Map.Entry<UUID, String>> ordered = labels.entrySet().stream()
        .filter(entry -> !entry.getValue().isBlank())
        .sorted(Map.Entry.<UUID, String>comparingByValue(spanish).thenComparing(Map.Entry.comparingByKey()))
        .toList();
    Map<UUID, Integer> ranks = new HashMap<>();
    int position = 0;
    String previous = "";
    for (var entry : ordered) {
      if (spanish.compare(previous, entry.getValue()) != 0) {
        position++;
        previous = entry.getValue();
      }
      ranks.put(entry.getKey(), position);
    }
    return ranks;
  }

  private static ConsumptionRole roleOf(String role) {
    if (role == null) {
      // Fuera del roster (ex-miembro o cohorte inactiva): queda sin pestaña.
      return null;
    }
    // Identidad, no permiso de acceso: el estado de la membresía no la filtra.
    return switch (role.trim().toUpperCase(Locale.ROOT)) {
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
            .put("size", query.size())
            .put("sort", query.order().column().name())
            .put("descending", query.order().descending())
            .put("group_by_course", query.groupByCourse());
    if (query.userId() != null) {
      filters.put("user_id", query.userId().toString());
    }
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
