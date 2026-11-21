package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGate;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.FunctionPin;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseStudentKeyPolicyPort.Policy;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.ChoiceRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.StudentKeyRouting.Resolution;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.CourseStudentKeyPolicyService.LevelState;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** La vista del alumno: para cada uno de sus cursos y cada nivel, qué key
 * usaría hoy un turno nuevo o por qué no usa ninguna. La elección sale de la
 * misma resolución sin efectos que usa la cadena real; acá solo se arma la
 * respuesta. */
@Service
public class StudentKeyCourseViewService {
  /** Tope de cursos por pedido. */
  public static final int MAX_COURSES = 30;
  /** Campo de los ids en los errores de validación. */
  private static final String FIELD = "course_ids";
  /** Modo sin key del alumno; es el que rige sin política. */
  private static final String SYSTEM_ONLY = CourseStudentKeyPolicyService.SYSTEM_ONLY;
  /** Razón de la compuerta cuando el sistema no tiene modelo asignado. */
  private static final String NO_MODEL_ASSIGNED = "NO_MODEL_ASSIGNED";
  /** Razón de la compuerta cuando solo sirve la key del docente. */
  private static final String TEACHER_KEY_ONLY = FunctionGate.Reason.FUNCTION_TEACHER_KEY_ONLY.name();

  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;
  /** Organización dueña de cada curso. */
  private final CourseOrganizationQueryPort owners;
  /** Membresía, de la que es dueño Courses. */
  private final CourseMembershipPort memberships;
  /** Política de los cursos. */
  private final CourseStudentKeyPolicyPort policies;
  /** Cadena real de keys. */
  private final StudentKeyRouting routing;
  /** Estado efectivo de cada función. */
  private final CourseStudentKeyPolicyService policyService;
  /** Proveedores admitidos. */
  private final StudentKeyCatalog catalog;

  // Dependencies injected by Spring; package-private because only the
  // container builds it.
  StudentKeyCourseViewService(OrganizationScopeContext organizationsParam,
      CourseOrganizationQueryPort ownersParam, CourseMembershipPort membershipsParam,
      CourseStudentKeyPolicyPort policiesParam, StudentKeyRouting routingParam,
      CourseStudentKeyPolicyService policyServiceParam, StudentKeyCatalog catalogParam) {
    this.organizations = organizationsParam;
    this.owners = ownersParam;
    this.memberships = membershipsParam;
    this.policies = policiesParam;
    this.routing = routingParam;
    this.policyService = policyServiceParam;
    this.catalog = catalogParam;
  }

  // - offeredProviders: proveedores que admite al menos uno de los cursos
  //   devueltos
  // - courses: cursos de la organización donde el alumno está inscripto
  public record View(List<String> offeredProviders, List<CourseView> courses) { }

  // - courseId: curso
  // - practiceMode: modo que rige; SYSTEM_ONLY si ningún nivel admite la
  //   key del alumno
  // - configuredPracticeMode: modo que fijó el docente
  // - byokAvailable: si algún nivel admite la key del alumno
  // - admittedProviders: proveedores con modelo fijado en el curso (vacío
  //   si no hay key propia posible)
  // - levels: los tres niveles
  public record CourseView(UUID courseId, String practiceMode, String configuredPracticeMode, boolean byokAvailable,
      List<String> admittedProviders, List<LevelView> levels) { }

  /** @param assistance nivel
   * @param source fuente del próximo turno
   * @param provider proveedor de la key que se usaría, o {@code null}
   * @param skippedKeys keys que se saltearían y por qué
   * @param unavailableReason por qué la función no responde, o {@code null}
   * @param byokApplicable si la función admite la key del alumno */
  public record LevelView(String assistance, NextTurnSource source, String provider, List<SkippedKey> skippedKeys,
      String unavailableReason, boolean byokApplicable) { }

  /** @param student alumno que consulta
   * @param courseIds cursos que el front dice que son suyos, hasta {@link
   *     #MAX_COURSES}
   * @param caller identidad del pedido, para la trazabilidad hacia Courses
   * @return la vista de los cursos de la organización donde es alumno activo;
   *     el resto se omite */
  public View view(UUID student, List<UUID> courseIds, CallerIdentity caller) {
    UUID organization = organizations.requireOrganizationId();
    List<CourseView> courses = new ArrayList<>();
    for (UUID course : activeCourses(student, courseIds, caller)) {
      courses.add(courseOf(organization, student, course));
    }
    Set<String> offered = new TreeSet<>();
    courses.forEach(course -> offered.addAll(course.admittedProviders()));
    return new View(List.copyOf(offered), courses);
  }

  /** @param student alumno
   * @param courseIds cursos que el front dice que son suyos
   * @param caller identidad del pedido
   * @return los de la organización donde es alumno activo; el resto se omite
   * @throws RuntimeException 422 si hay más de {@link #MAX_COURSES} */
  public List<UUID> activeCourses(UUID student, List<UUID> courseIds, CallerIdentity caller) {
    List<UUID> wanted = List.copyOf(new LinkedHashSet<>(courseIds));
    if (wanted.size() > MAX_COURSES) {
      throw CatalogCodes.unprocessable("Se pueden consultar hasta " + MAX_COURSES + " cursos por pedido.", FIELD,
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("max", MAX_COURSES));
    }
    UUID organization = organizations.requireOrganizationId();
    return wanted.stream().filter(course -> owners.find(course).filter(organization::equals).isPresent()
        && memberships.membership(course, student, caller).isActiveStudent()).toList();
  }

  private CourseView courseOf(UUID organization, UUID student, UUID course) {
    Optional<Policy> policy = policies.find(organization, course);
    String configured = policy.map(Policy::practiceMode).orElse(SYSTEM_ONLY);
    List<LevelState> effective = policyService.view(course).effective();
    boolean byok = effective.stream().anyMatch(LevelState::byokApplicable);
    // Con todos los niveles sin key propia (función apagada o solo docentes) la
    // key del alumno no se ofrece: el modo que rige es el del sistema.
    String mode = byok ? configured : SYSTEM_ONLY;
    Set<String> admitted = new TreeSet<>();
    if (byok) {
      Set<String> operative = Set.copyOf(catalog.admittedIds(organization, List.of(course)));
      policy.ifPresent(found -> found.pins().stream().map(FunctionPin::provider)
          .filter(operative::contains).forEach(admitted::add));
    }
    List<LevelView> levels = new ArrayList<>();
    for (Assistance level : Assistance.values()) {
      LevelState state = effective.stream().filter(candidate -> candidate.assistance().equals(level.name()))
          .findFirst().orElse(null);
      levels.add(levelOf(organization, student, course, mode, level, state));
    }
    return new CourseView(course, mode, configured, byok, List.copyOf(admitted), levels);
  }

  private LevelView levelOf(UUID organization, UUID student, UUID course, String mode, Assistance level,
      LevelState state) {
    String gate = state == null ? null : state.reason();
    boolean applicable = state == null || state.byokApplicable();
    Resolution resolution = routing.resolve(new ChoiceRequest(organization, AiCallDomain.ASSISTANT, level,
        level.modelFunction(), student, null, course, StudentKeyRouting.PRACTICE, mode, null));
    boolean byStudent = resolution.source() == NextTurnSource.STUDENT_PRIMARY
        || resolution.source() == NextTurnSource.STUDENT_BACKUP;
    // Sin modelo del sistema solo importa si el turno cae al sistema: una key
    // del alumno responde igual.
    // Igual el agente de código en TEACHER_KEY_ONLY: su propia key lo atiende.
    boolean ownKeyServes = byStudent && (NO_MODEL_ASSIGNED.equals(gate)
        || (level.modelFunction() == ModelFunction.CODE_AGENT && TEACHER_KEY_ONLY.equals(gate)));
    String reason = ownKeyServes ? null : gate;
    if (reason != null) {
      return new LevelView(level.name(), NextTurnSource.NONE, null, resolution.skipped(), reason, applicable);
    }
    return new LevelView(level.name(), resolution.source(), resolution.provider(), resolution.skipped(), null,
        applicable);
  }
}
