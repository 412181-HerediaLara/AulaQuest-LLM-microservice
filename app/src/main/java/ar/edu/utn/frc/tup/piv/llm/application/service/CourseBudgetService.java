package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.AllocationResult;
import ar.edu.utn.frc.tup.piv.llm.application.model.AssignAllocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.CourseBudgetView;
import ar.edu.utn.frc.tup.piv.llm.application.model.CoursePool;
import ar.edu.utn.frc.tup.piv.llm.application.model.NewAllocation;
import ar.edu.utn.frc.tup.piv.llm.application.model.StudentBudgetView;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.AllocationRules;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.EconomicContractUpgradeRequired;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.InvalidConsumptionParameterException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.IdempotencyConflictException;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ReasonText;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalBalanceGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

/** Bolsa de dinero de IA de un curso y su reparto entre los alumnos.
 * Un lock por curso serializa las escrituras: dos asignaciones simultaneas
 * no pueden superar el total. */
@Service
public class CourseBudgetService {
  /** Origen de lo que asigna un docente. */
  private static final String PROFESSOR_ASSIGNMENT = "PROFESSOR_ASSIGNMENT";
  /** Nombre del campo de alumnos en el cable. */
  private static final String STUDENT_IDS = "student_ids";
  /** Alumnos maximos por pedido; un curso tiene unos 180. */
  private static final int MAX_STUDENTS = 500;
  /** Campo del alumno en la respuesta guardada para repetir el pedido. */
  private static final String STUDENT_ID = "student_id";
  /** Campo del monto asignado en la respuesta guardada. */
  private static final String ALLOCATED = "allocated_usd";
  /** Campo del monto consumido en la respuesta guardada. */
  private static final String CONSUMED = "consumed_usd";
  /** Campo del total del curso en la respuesta guardada. */
  private static final String TOTAL = "total_usd";

  /** Bolsa y asignaciones. */
  private final CourseBudgetPort budgets;
  /** Lecturas agregadas del registro de llamadas. */
  private final AiConsumptionQueryPort queries;
  /** Alumnos activos del curso, segun courses-service. */
  private final ActiveStudentCheck activeStudents;
  /** Idempotencia, auditoria y transaccion. */
  private final AllocationBookkeeping bookkeeping;
  /** Protección del ledger, ausente solo en constructores de compatibilidad. */
  private final LogicalBalanceGuard logicalBalances;

  /** @param budgetsParam bolsa y asignaciones
   * @param queriesParam lecturas agregadas del registro de llamadas
   * @param membershipsParam membresia de cursos
   * @param bookkeepingParam idempotencia, auditoria y transaccion */
  public CourseBudgetService(
      CourseBudgetPort budgetsParam,
      AiConsumptionQueryPort queriesParam,
      CourseMembershipPort membershipsParam,
      AllocationBookkeeping bookkeepingParam) {
    this(budgetsParam, queriesParam, membershipsParam, bookkeepingParam, null);
  }

  /** Constructor runtime con pisos financieros canónicos para los comandos.
   * @param budgetsParam asignaciones
   * @param queriesParam consumo físico
   * @param membershipsParam membresía
   * @param bookkeepingParam transacción
   * @param logicalParam mínimos del ledger */
  @Autowired
  public CourseBudgetService(CourseBudgetPort budgetsParam, AiConsumptionQueryPort queriesParam,
      CourseMembershipPort membershipsParam, AllocationBookkeeping bookkeepingParam,
      LogicalBalanceGuard logicalParam) {
    this.budgets = budgetsParam;
    this.queries = queriesParam;
    this.activeStudents = new ActiveStudentCheck(membershipsParam);
    this.bookkeeping = bookkeepingParam;
    logicalBalances = logicalParam;
  }

  /** Fija el total del curso como una version nueva.
   * @param courseCohortId curso-cohorte
   * @param totalText total en USD, cadena decimal
   * @param reason motivo, obligatorio
   * @param actor administrador que lo fija
   * @return la bolsa vigente */
  public CourseBudgetView fixTotal(
      UUID courseCohortId, String totalText, String reason, CallerIdentity actor) {
    BigDecimal total = FundsAmount.parse(totalText);
    String note = ReasonText.required(reason);
    UUID author = requireAuthor(actor);
    return bookkeeping.inTransaction(
        () -> {
          budgets.lockCourse(courseCohortId);
          Optional<CourseBudgetEntry> current = budgets.latestBudget(courseCohortId);
          boolean unchanged = current.isPresent() && current.get().totalUsd().compareTo(total) == 0;
          if (!unchanged && budgets.requiresContributionCommand(courseCohortId)) {
            throw new EconomicContractUpgradeRequired();
          }
          BigDecimal allocated = sum(budgets.latestAllocations(courseCohortId).values());
          AllocationRules.requireTotalCoversAllocated(total, allocated.add(courseFloor(courseCohortId)));
          if (current.isPresent() && current.get().totalUsd().compareTo(total) == 0) {
            return view(courseCohortId, current, allocated, false);
          }
          int version = current.map(entry -> entry.version() + 1).orElse(1);
          UUID id = budgets.appendBudget(courseCohortId, version, total, note, author);
          ObjectNode details =
              bookkeeping
                  .newNode()
                  .put("course_cohort_id", courseCohortId.toString())
                  .put("version", version)
                  .put(TOTAL, total.toPlainString())
                  .put("reason", note);
          bookkeeping.audit("consumption.course-budget.fixed", "course-ai-budget", id, actor, details);
          return view(courseCohortId, budgets.latestBudget(courseCohortId), allocated, false);
        });
  }

  /** @param courseCohortId curso-cohorte
   * @param includeNonAi si cuenta el consumo cuando el curso no usa IA
   * @return la bolsa vigente, con lo asignado y lo consumido */
  public CourseBudgetView budget(UUID courseCohortId, boolean includeNonAi) {
    return view(
        courseCohortId,
        budgets.latestBudget(courseCohortId),
        sum(budgets.latestAllocations(courseCohortId).values()),
        includeNonAi);
  }

  /** Auditoría obligatoria previa a lecturas administrativas de bolsa o asignaciones.
   * @param course cohorte autorizada
   * @param actor identidad confiable
   * @param includeNonAi filtro de consumo
   * @param students si se consulta el reparto individual */
  public void auditRead(UUID course, CallerIdentity actor, boolean includeNonAi, boolean students) {
    var details = bookkeeping.newNode().put("course_cohort_id", course.toString())
        .put("include_non_ai", includeNonAi);
    bookkeeping.audit(students ? "consumption.allocations.queried" : "consumption.course-budget.queried",
        "course-ai-budget", course, actor, details);
  }

  /** @param courseCohortId curso-cohorte
   * @param includeNonAi si cuenta el consumo cuando el curso no usa IA
   * @return los alumnos con dinero asignado; el resto del padron lo completa
   *     quien consulta con la lista de Courses */
  public List<StudentBudgetView> students(UUID courseCohortId, boolean includeNonAi) {
    Map<UUID, BigDecimal> allocations = budgets.latestAllocations(courseCohortId);
    Map<UUID, BigDecimal> consumed = queries.consumedByUser(courseCohortId, includeNonAi);
    return allocations.entrySet().stream()
        .map(entry -> student(entry.getKey(), entry.getValue(), consumed))
        .sorted(Comparator.comparing(item -> item.studentId().toString()))
        .toList();
  }

  /** @param courseCohortId curso-cohorte
   * @param learner el propio alumno
   * @return lo suyo en ese curso; su consumo real, sin filtrar por IA
   * @throws CodedException 403 si no es alumno activo del curso */
  public StudentBudgetView mine(UUID courseCohortId, CallerIdentity learner) {
    UUID studentId = requireAuthor(learner);
    activeStudents.require(courseCohortId, studentId, learner);
    Map<UUID, BigDecimal> allocations = budgets.latestAllocations(courseCohortId);
    return student(
        studentId,
        allocations.getOrDefault(studentId, BigDecimal.ZERO),
        queries.consumedByUser(courseCohortId, true));
  }

  /** Asigna el mismo monto total a uno o varios alumnos, todo o nada.
   * Repetir el pedido con la misma clave y el mismo contenido devuelve el
   * mismo resultado sin duplicar.
   * @param command pedido, sin validar el monto
   * @return los alumnos tocados y la bolsa resultante */
  public AllocationResult assign(AssignAllocation command) {
    BigDecimal amount = FundsAmount.parse(command.amountUsd());
    String note = ReasonText.optional(command.reason());
    List<UUID> ids = distinct(command.studentIds());
    CallerIdentity actor = command.actor();
    UUID author = requireAuthor(actor);
    Optional<JsonNode> replayed =
        replay(command, hash(ids, amount, note));
    if (replayed.isPresent()) {
      return fromStored(replayed.get());
    }
    try {
      activeStudents.requireAll(command.courseCohortId(), ids, actor);
      return bookkeeping.inTransaction(() -> apply(command, ids, amount, note, author));
    } catch (RuntimeException exception) {
      bookkeeping.release(actor, command.idempotencyKey());
      throw exception;
    }
  }

  private AllocationResult apply(
      AssignAllocation command, List<UUID> ids, BigDecimal amount, String note, UUID author) {
    UUID course = command.courseCohortId();
    budgets.lockCourse(course);
    BigDecimal total =
        budgets.latestBudget(course).map(CourseBudgetEntry::totalUsd).orElse(BigDecimal.ZERO);
    Map<UUID, BigDecimal> current = budgets.latestAllocations(course);
    BigDecimal allocated = sum(current.values());
    Map<UUID, BigDecimal> consumed = queries.consumedByUser(course, true);
    var floors = logicalBalances == null ? Map.<UUID, BigDecimal>of() : logicalBalances.recordedStudents(course);
    var sourceExcess = logicalBalances == null ? Map.<UUID, BigDecimal>of() : logicalBalances.attributionExcess(course);
    BigDecimal increase = BigDecimal.ZERO;
    BigDecimal absorbedExcess = BigDecimal.ZERO;
    for (UUID id : ids) {
      BigDecimal before = current.getOrDefault(id, BigDecimal.ZERO);
      BigDecimal commitment = floors.getOrDefault(id, BigDecimal.ZERO);
      // El costo físico sigue en el DTO informativo;
      // solo el ledger fija el piso monetario.
      AllocationRules.requireNotBelowConsumed(amount, commitment);
      increase = increase.add(amount.subtract(before));
      BigDecimal absorbed = sourceExcess.containsKey(id)
          ? amount.subtract(before).max(BigDecimal.ZERO).min(sourceExcess.get(id))
          : commitment.subtract(before).max(BigDecimal.ZERO).subtract(commitment.subtract(amount).max(BigDecimal.ZERO));
      absorbedExcess = absorbedExcess.add(absorbed);
    }
    // Cubrir deuda con asignación no reserva dos veces el exceso.
    AllocationRules.requireRoom(total, allocated.add(courseFloor(course)).subtract(absorbedExcess), increase);
    budgets.appendAllocations(
        PROFESSOR_ASSIGNMENT,
        ids.stream()
            .map(
                id ->
                    new NewAllocation(
                        course, id, amount, note, command.idempotencyKey(), author, command.actor()))
            .toList());
    List<StudentBudgetView> views =
        ids.stream().map(id -> student(id, amount, consumed)).toList();
    AllocationResult result =
        new AllocationResult(views, new CoursePool(total, allocated.add(increase)));
    ObjectNode details =
        bookkeeping
            .newNode()
            .put("course_cohort_id", course.toString())
            .put("students", ids.size())
            .put(ALLOCATED, amount.toPlainString())
            .put("reason", note);
    bookkeeping.audit(
        "consumption.student-allocation.assigned",
        "student-ai-allocation",
        command.idempotencyKey(),
        command.actor(),
        details);
    bookkeeping.complete(
        command.actor(), command.idempotencyKey(), command.idempotencyKey(), store(result));
    return result;
  }

  private Optional<JsonNode> replay(AssignAllocation command, String legacyHash) {
    String scoped = digest("allocation-v2|" + command.courseCohortId() + "|" + legacyHash);
    try {
      return bookkeeping.replay(command.actor(), command.idempotencyKey(), scoped);
    } catch (IdempotencyConflictException conflict) {
      // Preserve namespace and history. Legacy hashes require
      // immutable destination evidence before accepting a replay.
      if (!budgets.allocationCourses(command.actor().delegatedUserId(), command.idempotencyKey())
          .equals(Set.of(command.courseCohortId()))) {
        throw conflict;
      }
      return bookkeeping.replay(command.actor(), command.idempotencyKey(), legacyHash);
    }
  }

  private CourseBudgetView view(
      UUID course, Optional<CourseBudgetEntry> current, BigDecimal allocated, boolean includeNonAi) {
    return new CourseBudgetView(
        course, current.orElse(null), allocated, queries.consumedInCourse(course, includeNonAi));
  }

  private static StudentBudgetView student(
      UUID id, BigDecimal allocated, Map<UUID, BigDecimal> consumed) {
    return new StudentBudgetView(id, allocated, consumed.getOrDefault(id, BigDecimal.ZERO));
  }

  private static BigDecimal sum(Collection<BigDecimal> amounts) {
    return amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  private BigDecimal courseFloor(UUID course) {
    return logicalBalances == null ? BigDecimal.ZERO : logicalBalances.recordedCourse(course);
  }

  private static List<UUID> distinct(List<UUID> studentIds) {
    if (studentIds == null || studentIds.isEmpty()) {
      throw new InvalidConsumptionParameterException(
          STUDENT_IDS, "student_ids debe traer al menos un alumno");
    }
    List<UUID> ids = new ArrayList<>(new LinkedHashSet<>(studentIds));
    if (ids.size() > MAX_STUDENTS) {
      throw new InvalidConsumptionParameterException(
          STUDENT_IDS, "student_ids admite como maximo " + MAX_STUDENTS + " alumnos");
    }
    return ids;
  }

  private static UUID requireAuthor(CallerIdentity actor) {
    if (actor == null || actor.delegatedUserId() == null) {
      throw new CodedException(
          CatalogCodes.LLM_DELEGATED_IDENTITY_INVALID, "Falta la identidad del usuario");
    }
    return actor.delegatedUserId();
  }

  private static String hash(List<UUID> ids, BigDecimal amount, String note) {
    String text =
        ids.stream().map(UUID::toString).sorted().reduce("", (a, b) -> a + b + ",")
            + "|" + amount.toPlainString() + "|" + (note == null ? "" : note);
    return digest(text);
  }

  private static String digest(String text) {
    try {
      return HexFormat.of()
          .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 no disponible", exception);
    }
  }

  private JsonNode store(AllocationResult result) {
    ObjectNode node = bookkeeping.newNode();
    node.put(TOTAL, result.pool().totalUsd().toPlainString());
    node.put(ALLOCATED, result.pool().allocatedUsd().toPlainString());
    var students = node.putArray("students");
    for (StudentBudgetView student : result.students()) {
      students.addObject()
          .put(STUDENT_ID, student.studentId().toString())
          .put(ALLOCATED, student.allocatedUsd().toPlainString())
          .put(CONSUMED, student.consumedUsd().toPlainString());
    }
    return node;
  }

  private static AllocationResult fromStored(JsonNode node) {
    List<StudentBudgetView> students = new ArrayList<>();
    for (JsonNode item : node.get("students")) {
      students.add(
          new StudentBudgetView(
              UUID.fromString(item.get(STUDENT_ID).asText()),
              new BigDecimal(item.get(ALLOCATED).asText()),
              new BigDecimal(item.get(CONSUMED).asText())));
    }
    return new AllocationResult(
        students,
        new CoursePool(
            new BigDecimal(node.get(TOTAL).asText()), new BigDecimal(node.get(ALLOCATED).asText())));
  }
}
