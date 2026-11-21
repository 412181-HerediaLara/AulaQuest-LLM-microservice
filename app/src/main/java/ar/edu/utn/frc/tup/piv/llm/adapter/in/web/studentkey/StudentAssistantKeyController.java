package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.CourseViewResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.KeyItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.KeyOverview;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.OrderKeysRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.SaveKeyRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.TestKeyRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.TestResult;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentAssistantKeyService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentAssistantKeyService.SaveCommand;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyCourseViewService;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** La key propia del alumno para el asistente del IDE (BYOK). Cada alumno
 * maneja solo la suya; ninguna respuesta devuelve la key, solo su máscara y su
 * estado. */
@RestController
@RequestMapping("${app.api.private-path}/me/assistant-key")
public class StudentAssistantKeyController {
  /** Permiso de la ruta. */
  private static final String PERMISSION = "llm.assistant-key.manage";
  /** Parámetro y campo de los cursos del alumno. */
  private static final String COURSE_IDS = "course_ids";

  /** Casos de uso de la key del alumno. */
  private final StudentAssistantKeyService service;

  /** Vista por curso. */
  private final StudentKeyCourseViewService courseView;

  /** @param serviceParam casos de uso de la key del alumno
   * @param courseViewParam vista de la key que usa cada curso */
  public StudentAssistantKeyController(StudentAssistantKeyService serviceParam,
      StudentKeyCourseViewService courseViewParam) {
    this.service = serviceParam;
    this.courseView = courseViewParam;
  }

  private static List<UUID> parseCourses(String courseIds) {
    try {
      return Arrays.stream(courseIds == null ? new String[0] : courseIds.split(",")).map(String::trim)
          .filter(value -> !value.isEmpty()).map(UUID::fromString).toList();
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable("course_ids debe ser una lista de ids separados por coma.", COURSE_IDS,
          CatalogCodes.VALIDATION_INVALID_FORMAT, Map.of(), invalid);
    }
  }

  // Los proveedores de catálogo de un curso solo valen para sus alumnos activos.
  private List<UUID> activeCourses(String courseIds) {
    List<UUID> ids = parseCourses(courseIds);
    if (ids.isEmpty()) {
      return List.of();
    }
    var actor = GatewayUserSupport.requireHumanAccount();
    return courseView.activeCourses(actor.delegatedUserId(), ids, actor);
  }

  private static UUID me() {
    return GatewayUserSupport.requireHumanAccount().delegatedUserId();
  }

  /** @param courseIds cursos del alumno (coma), opcionales
   * @return proveedores admitidos, consentimiento vigente y mis keys enmascaradas */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = PERMISSION, legacyRoles = {STUDENT_ROLE})
  @GetMapping
  public KeyOverview overview(@RequestParam(name = COURSE_IDS, required = false) String courseIds) {
    return KeyOverview.from(service.overview(me(), activeCourses(courseIds)));
  }

  /** Qué key usaría cada uno de mis cursos, por nivel. Los cursos de otra
   * organización o donde no soy alumno activo se omiten sin error.
   * @param courseIds ids de cohorte separados por coma, hasta 30
   * @return proveedores a ofrecer y, por curso, los tres niveles; 422 si hay
   *     más de 30 o un id inválido */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = PERMISSION, legacyRoles = {STUDENT_ROLE})
  @GetMapping("/courses")
  public CourseViewResponse courses(@RequestParam(name = COURSE_IDS, required = false) String courseIds) {
    var actor = GatewayUserSupport.requireHumanAccount();
    List<UUID> ids = parseCourses(courseIds);
    if (ids.isEmpty()) {
      throw CatalogCodes.unprocessable("course_ids es obligatorio.", COURSE_IDS,
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    return CourseViewResponse.from(courseView.view(actor.delegatedUserId(), ids, actor));
  }

  /** Define cuál key es la principal y cuál el respaldo, sin recargar las
   * keys.
   * @param request proveedores de las keys guardadas, del principal al
   *     respaldo
   * @return las keys en el orden nuevo; 422 si la lista no coincide con las
   *     guardadas */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = PERMISSION, legacyRoles = {STUDENT_ROLE})
  @PutMapping("/order")
  public KeyOverview order(@RequestBody OrderKeysRequest request) {
    request.rejectUnknownFields();
    return KeyOverview.from(service.reorder(me(), request.providers()));
  }

  /** Prueba la key con el proveedor y, si la acepta, la guarda o la rota.
   * @param provider proveedor admitido
   * @param request key y consentimiento
   * @param courseIds cursos del alumno (coma), opcionales
   * @return la key guardada, enmascarada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = PERMISSION, legacyRoles = {STUDENT_ROLE})
  @PutMapping("/{provider}")
  public KeyItem save(@PathVariable String provider, @RequestBody SaveKeyRequest request,
      @RequestParam(name = COURSE_IDS, required = false) String courseIds) {
    request.rejectUnknownFields();
    UUID student = me();
    return KeyItem.from(service.save(student,
        new SaveCommand(provider, request.secret(), request.consent(), request.accepted()),
        activeCourses(courseIds)));
  }

  /** @param provider proveedor admitido; 404 si no cargó una key de ese proveedor */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = PERMISSION, legacyRoles = {STUDENT_ROLE})
  @DeleteMapping("/{provider}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void remove(@PathVariable String provider) {
    service.remove(me(), provider);
  }

  /** Con {@code api_key} prueba esa key sin guardarla; sin cuerpo prueba la guardada.
   * @param provider proveedor admitido
   * @param request key a probar, opcional
   * @param courseIds cursos del alumno (coma), opcionales
   * @return si la acepta y la latencia; 424 con la razón si no */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(value = PERMISSION, legacyRoles = {STUDENT_ROLE})
  @PostMapping("/{provider}/connection-test")
  public TestResult test(@PathVariable String provider,
      @RequestBody(required = false) TestKeyRequest request,
      @RequestParam(name = COURSE_IDS, required = false) String courseIds) {
    UUID student = me();
    List<UUID> courses = activeCourses(courseIds);
    if (request == null || request.secret() == null) {
      return new TestResult(true, service.testStored(student, provider, courses));
    }
    request.rejectUnknownFields();
    return new TestResult(true, service.testNew(student, provider, request.secret(), courses));
  }
}
