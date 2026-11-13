package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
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
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** La vista del alumno: para cada uno de sus cursos y cada nivel, qué key usaría hoy un turno nuevo
 * o por qué no usa ninguna. La elección sale de la misma resolución sin efectos que usa la cadena
 * real; acá solo se arma la respuesta. */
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

  /** @param organizationsParam organización del pedido
   * @param ownersParam organización dueña de cada curso
   * @param membershipsParam membresía de Courses
   * @param policiesParam política de los cursos
   * @param routingParam cadena real de keys
   * @param policyServiceParam estado efectivo de cada función
   * @param catalogParam proveedores admitidos */
  public StudentKeyCourseViewService(OrganizationScopeContext organizationsParam,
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

  /** @param offeredProviders proveedores que admite al menos uno de los cursos devueltos
   * @param courses cursos de la organización donde el alumno está inscripto */
  public record View(List<String> offeredProviders, List<CourseView> courses) { }

  /** @param courseId curso
   * @param practiceMode modo de práctica vigente
   * @param admittedProviders proveedores con modelo fijado en el curso
   * @param levels los tres niveles */
  public record CourseView(UUID courseId, String practiceMode, List<String> admittedProviders,
      List<LevelView> levels) { }

  /** @param assistance nivel
   * @param source fuente del próximo turno
   * @param provider proveedor de la key que se usaría, o {@code null}
   * @param skippedKeys keys que se saltearían y por qué
   * @param unavailableReason por qué la función no responde, o {@code null} */
  public record LevelView(String assistance, NextTurnSource source, String provider, List<SkippedKey> skippedKeys,
      String unavailableReason) { }

  /** @param student alumno que consulta
   * @param courseIds cursos que el front dice que son suyos, hasta {@link #MAX_COURSES}
   * @param caller identidad del pedido, para la trazabilidad hacia Courses
   * @return la vista de los cursos de la organización donde es alumno activo; el resto se omite */
  public View view(UUID student, List<UUID> courseIds, CallerIdentity caller) {
    List<UUID> wanted = List.copyOf(new LinkedHashSet<>(courseIds));
    if (wanted.size() > MAX_COURSES) {
      throw CatalogCodes.unprocessable("Se pueden consultar hasta " + MAX_COURSES + " cursos por pedido.", FIELD,
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("max", MAX_COURSES));
    }
    UUID organization = organizations.requireOrganizationId();
    List<CourseView> courses = new ArrayList<>();
    for (UUID course : wanted) {
      if (owners.find(course).filter(organization::equals).isPresent()
          && memberships.membership(course, student, caller).isActiveStudent()) {
        courses.add(courseOf(organization, student, course));
      }
    }
    Set<String> offered = new TreeSet<>();
    courses.forEach(course -> offered.addAll(course.admittedProviders()));
    return new View(List.copyOf(offered), courses);
  }

  private CourseView courseOf(UUID organization, UUID student, UUID course) {
    Optional<Policy> policy = policies.find(organization, course);
    String mode = policy.map(Policy::practiceMode).orElse(SYSTEM_ONLY);
    Set<String> admitted = new TreeSet<>();
    policy.ifPresent(found -> found.pins().stream().map(FunctionPin::provider)
        .filter(provider -> catalog.find(provider).isPresent()).forEach(admitted::add));
    List<LevelState> effective = policyService.view(course).effective();
    List<LevelView> levels = new ArrayList<>();
    for (Assistance level : Assistance.values()) {
      String gate = effective.stream().filter(state -> state.assistance().equals(level.name()))
          .findFirst().map(LevelState::reason).orElse(null);
      levels.add(levelOf(organization, student, course, mode, level, gate));
    }
    return new CourseView(course, mode, List.copyOf(admitted), levels);
  }

  private LevelView levelOf(UUID organization, UUID student, UUID course, String mode, Assistance level,
      String gate) {
    Resolution resolution = routing.resolve(new ChoiceRequest(organization, AiCallDomain.ASSISTANT, level,
        level.modelFunction(), student, null, course, StudentKeyRouting.PRACTICE, mode, null));
    boolean byStudent = resolution.source() == NextTurnSource.STUDENT_PRIMARY
        || resolution.source() == NextTurnSource.STUDENT_BACKUP;
    // Sin modelo del sistema solo importa si el turno cae al sistema: una key del alumno responde igual.
    String reason = NO_MODEL_ASSIGNED.equals(gate) && byStudent ? null : gate;
    if (reason != null) {
      return new LevelView(level.name(), NextTurnSource.NONE, null, resolution.skipped(), reason);
    }
    return new LevelView(level.name(), resolution.source(), resolution.provider(), resolution.skipped(), null);
  }
}
