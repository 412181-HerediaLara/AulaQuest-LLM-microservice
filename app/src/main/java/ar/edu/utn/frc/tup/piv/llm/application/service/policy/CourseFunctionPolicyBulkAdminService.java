package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseFunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.CourseFunctionPolicyException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Orquesta las operaciones masivas de excepciones completas por curso. */
@Service
public class CourseFunctionPolicyBulkAdminService {
  /** Maximum courses accepted in one request. */
  private static final int MAX_COURSES = 200;
  /** Explicit status for invalid course lists. */
  private static final int BAD_REQUEST = 400;
  /** Parameter key for the affected course list. */
  private static final String COURSE_IDS = "course_ids";
  /** Single-course application rules and writes. */
  private final CourseFunctionPolicyAdminService singles;
  /** Course exception persistence. */
  private final CourseFunctionPolicyPort policies;
  /** Course ownership lookup. */
  private final PersonalKeyOrganization courseOrganizations;
  /** Organization scope of the current request. */
  private final OrganizationScopeContext organizationScope;

  /** @param singlesParam casos de uso single-course compartidos
   * @param dependencies persistencia de excepciones */
  public CourseFunctionPolicyBulkAdminService(CourseFunctionPolicyAdminService singlesParam,
      CourseFunctionPolicyDependencies dependencies) {
    this.singles = singlesParam;
    this.policies = dependencies.coursePolicies();
    this.courseOrganizations = dependencies.courseOrganizations();
    this.organizationScope = dependencies.availabilityPorts().organizations();
  }

  /** Valida el tamaño y la unicidad del lote antes de convertir el resto del request.
   * @param courseIds cursos recibidos */
  public void validateIds(List<UUID> courseIds) {
    validateIdsInternal(courseIds);
  }

  /** Aplica una política a todos los cursos del lote o a ninguno.
   * @param request cambio masivo
   * @return excepciones resultantes */
  @Transactional
  public List<CourseFunctionPolicyException> change(CourseFunctionPolicyAdminService.BulkChange request) {
    validateIdsInternal(request.courseIds());
    requireOrganizations(request.organizationId(), request.courseIds());
    Map<UUID, Integer> versions = request.versions() == null ? Map.of() : request.versions();
    requireVersions(request.organizationId(), request.function(), request.courseIds(), versions, false);
    List<CourseFunctionPolicyException> result = new ArrayList<>();
    for (UUID courseId : request.courseIds()) {
      try {
        int version = versions.containsKey(courseId) ? versions.get(courseId)
            : policies.findAny(request.organizationId(), courseId, request.function())
                .map(exception -> exception.policy().version()).orElse(0);
        result.add(singles.change(new CourseFunctionPolicyAdminService.CourseChange(request.organizationId(),
            courseId, request.function(), request.change(), request.actor(), version)));
      } catch (CodedException invalid) {
        throw withCourseId(invalid, courseId);
      }
    }
    return List.copyOf(result);
  }

  /** Ejecuta bajas del lote en una sola transacción.
   * @param request comando de baja masiva
   * @return excepciones resultantes */
  @Transactional
  public List<CourseFunctionPolicyException> remove(CourseFunctionPolicyAdminService.BulkRemoval request) {
    validateIdsInternal(request.courseIds());
    requireOrganizations(request.organizationId(), request.courseIds());
    Map<UUID, Integer> versions = request.versions() == null ? Map.of() : request.versions();
    requireVersions(request.organizationId(), request.function(), request.courseIds(), versions, true);
    List<CourseFunctionPolicyException> result = new ArrayList<>();
    for (UUID courseId : request.courseIds()) {
      try {
        int version = versions.containsKey(courseId) ? versions.get(courseId)
            : policies.find(request.organizationId(), courseId, request.function())
                .orElseThrow(() -> notFound(List.of(courseId))).policy().version();
        result.add(singles.remove(request.organizationId(), courseId, request.function(),
            new CourseFunctionPolicyAdminService.Removal(request.reason(), request.effectiveAt(), version,
                request.acknowledgeDependents(), request.actor())));
      } catch (CodedException invalid) {
        throw withCourseId(invalid, courseId);
      }
    }
    return List.copyOf(result);
  }

  /** Calcula impacto agregado en un máximo de 200 cursos.
   * @param organizationId organización
   * @param courseIds cursos
   * @param function función
   * @param mode modo simulado
   * @return totales y detalle por curso */
  @Transactional(readOnly = true)
  public CourseFunctionPolicyAdminService.BulkImpact impact(UUID organizationId, List<UUID> courseIds,
      ModelFunction function, FunctionMode mode) {
    validateIdsInternal(courseIds);
    requireOrganizations(organizationId, courseIds);
    List<CourseFunctionPolicyAdminService.CourseImpact> perCourse = courseIds.stream()
        .map(id -> new CourseFunctionPolicyAdminService.CourseImpact(id, singles.impact(organizationId, id, function,
            mode))).toList();
    int affected = perCourse.stream().mapToInt(item -> item.impact().coursesAffected()).sum();
    int keys = perCourse.stream().mapToInt(item -> item.impact().teacherKeysAffected()).sum();
    Integer withoutTutor = function == ModelFunction.MODERATOR
        ? perCourse.stream().mapToInt(item -> item.impact().coursesWithoutTutor() == null
            ? 0 : item.impact().coursesWithoutTutor()).sum() : null;
    List<FunctionPolicyAdminService.Dependent> dependents = function == ModelFunction.MODERATOR
        ? List.of(new FunctionPolicyAdminService.Dependent(ModelFunction.TUTOR, withoutTutor),
            new FunctionPolicyAdminService.Dependent(ModelFunction.AGENT, withoutTutor)) : List.of();
    FunctionPolicyAdminService.Impact total = new FunctionPolicyAdminService.Impact(function, mode, affected,
        withoutTutor, dependents, keys);
    return new CourseFunctionPolicyAdminService.BulkImpact(total, perCourse);
  }

  private void requireOrganizations(UUID organizationId, List<UUID> courseIds) {
    List<UUID> foreign = courseIds.stream()
        .filter(id -> courseOrganizations.organizationOfCourse(id).filter(organizationId::equals).isEmpty()
            || !organizationScope.organizationFilter().equals(organizationId)).toList();
    if (!foreign.isEmpty()) {
      throw new CodedException("LLM_COURSE_COHORT_NOT_FOUND", "No se encontraron cursos en la organización",
          Map.of(COURSE_IDS, foreign));
    }
  }

  private void requireVersions(UUID organizationId, ModelFunction function, List<UUID> courseIds,
      Map<UUID, Integer> versions, boolean requireActive) {
    List<UUID> conflicts = new ArrayList<>();
    for (UUID courseId : courseIds) {
      var found = requireActive ? policies.find(organizationId, courseId, function)
          : policies.findAny(organizationId, courseId, function);
      if (requireActive && found.isEmpty()) {
        throw notFound(List.of(courseId));
      }
      int actual = found.map(exception -> exception.policy().version()).orElse(0);
      Integer expected = versions.get(courseId);
      if (expected != null && expected != actual) {
        conflicts.add(courseId);
      }
    }
    if (!conflicts.isEmpty()) {
      throw new CodedException(CatalogCodes.CONFLICT, "Las políticas cambiaron desde las versiones leídas",
          Map.of("function", function.name(), COURSE_IDS, conflicts));
    }
  }

  private static void validateIdsInternal(List<UUID> courseIds) {
    if (courseIds == null || courseIds.isEmpty() || courseIds.size() > MAX_COURSES
        || new HashSet<>(courseIds).size() != courseIds.size() || courseIds.stream().anyMatch(java.util.Objects::isNull)) {
      throw new CodedException(CatalogCodes.LLM_FUNCTION_POLICY_INVALID,
          "course_ids debe contener entre 1 y 200 cursos sin repetidos", Map.of("field", COURSE_IDS))
          .withHttpStatus(BAD_REQUEST);
    }
  }

  private static CodedException notFound(List<UUID> courseIds) {
    return new CodedException("LLM_COURSE_COHORT_NOT_FOUND", "No se encontró la excepción de política del curso",
        Map.of(COURSE_IDS, courseIds));
  }

  private static CodedException withCourseId(CodedException error, UUID courseId) {
    Map<String, Object> params = new HashMap<>(error.params());
    params.put("course_id", courseId);
    CodedException enriched = new CodedException(error.code(), error.getMessage(), params, error.errors(), error);
    return error.httpStatus() == null ? enriched : enriched.withHttpStatus(error.httpStatus());
  }
}
