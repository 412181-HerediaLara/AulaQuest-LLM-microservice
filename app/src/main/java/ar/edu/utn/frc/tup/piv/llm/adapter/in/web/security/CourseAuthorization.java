package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseResourceAuthorizationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOrganizationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Authorizes course-scoped teacher operations against the owner: courses-service. */
@Component
public class CourseAuthorization implements CourseResourceAuthorizationPort {
  /** Registro de la configuración con la que arranca el control. */
  private static final Logger LOG = LoggerFactory.getLogger(CourseAuthorization.class);

  /** Consulta la membresía del actor en el curso contra courses-service. */
  private final CourseMembershipPort memberships;

  /** Si el usuario del Gateway también debe ser docente de la cohorte. */
  private final boolean requireMembership;

  /**
   * Organization administration: operates any course of the organization
   * without being a member.
   */
  private final OrganizationAdministration administration;
  /** Validated course owners; checked before an administrative bypass. */
  private final CourseOrganizationQueryPort owners;
  /** Trusted organization of the caller. */
  private final OrganizationScopeContext organizations;
  /** Person permission check for mixed HTTP routes after the M2M scope check. */
  private final DelegatedCoursePermission delegatedPermissions;

  /**
   * Constructor que exige la membresía de la cohorte (comportamiento por defecto).
   *
   * @param membershipsParam puerto de consulta de membresías de curso.
   */
  public CourseAuthorization(CourseMembershipPort membershipsParam) {
    this(membershipsParam, true);
  }

  /**
   * @param membershipsParam puerto de consulta de membresías de curso.
   * @param requireMembershipParam si el usuario debe ser docente de la cohorte.
   */
  public CourseAuthorization(CourseMembershipPort membershipsParam, boolean requireMembershipParam) {
    this(membershipsParam, requireMembershipParam, OrganizationAdministration.NONE);
  }

  /**
   * @param membershipsParam puerto de consulta de membresías de curso.
   * @param requireMembershipParam si el usuario debe ser docente de la cohorte.
   * @param administrationParam decides by permission who administers the
   *     organization.
   */
  public CourseAuthorization(
      CourseMembershipPort membershipsParam,
      boolean requireMembershipParam,
      OrganizationAdministration administrationParam) {
    this(membershipsParam, requireMembershipParam, administrationParam, null, new OrganizationScopeContext("off"), null);
  }

  /** @param membershipsParam course membership port
   * @param requireMembershipParam whether membership is required
   * @param administrationParam organization administration permission
   * @param ownersParam validated course owners
   * @param organizationsParam trusted caller context
   * @param delegatedPermissionsParam official delegated-person evaluator */
  @org.springframework.beans.factory.annotation.Autowired
  public CourseAuthorization(CourseMembershipPort membershipsParam,
      @Value("${llm.generator.require-membership:true}") boolean requireMembershipParam,
      OrganizationAdministration administrationParam, CourseOrganizationQueryPort ownersParam,
      OrganizationScopeContext organizationsParam, DelegatedCoursePermission delegatedPermissionsParam) {
    this.memberships = membershipsParam;
    this.requireMembership = requireMembershipParam;
    this.administration = administrationParam;
    this.owners = ownersParam;
    this.organizations = organizationsParam;
    this.delegatedPermissions = delegatedPermissionsParam;
    if (!requireMembershipParam) {
      LOG.warn(
          "llm.generator.require-membership=false: cualquier PROFESSOR opera sobre cualquier"
              + " cohorte. Es transitorio hasta el alta del cliente en Identity (historia 8091)");
    }
  }

  /** Leer la IA del curso: ADMIN, o docente activo con los roles de Cursos
   * (PROFESSOR, GESTOR, solo lectura); antes solo TEACHER/DOCENTE (HU 10108).
   * @param courseId curso sobre el que se exige el rol.
   * @param serviceRule autorización vigente para servicios.
   * @return la identidad del llamador autorizado. */
  public CallerIdentity requireCourseManager(UUID courseId, Supplier<CallerIdentity> serviceRule) {
    requireCourseOrganization(courseId);
    Optional<CallerIdentity> user = GatewayUserSupport.gatewayUser();
    if (user.isPresent() && administration.holds()) {
      return user.get();
    }
    CallerIdentity actor = user.orElseGet(serviceRule);
    requireCourseTeacher(courseId, actor);
    return actor;
  }

  /** Cambiar la IA del curso (keys, modelos, asignaciones): ADMIN, o docente
   * activo con escritura en Cursos; el de solo lectura no cambia (HU 10108).
   * @param courseId curso sobre el que se exige el permiso.
   * @param serviceRule autorización vigente para servicios.
   * @return la identidad del llamador autorizado. */
  public CallerIdentity requireCourseEditor(UUID courseId, Supplier<CallerIdentity> serviceRule) {
    requireCourseOrganization(courseId);
    Optional<CallerIdentity> user = GatewayUserSupport.gatewayUser();
    if (user.isPresent() && administration.holds()) {
      return user.get();
    }
    CallerIdentity actor = user.orElseGet(serviceRule);
    requireCourseMutation(courseId, actor);
    return actor;
  }

  /**
   * Cambiar la IA del sistema de un curso: solo el ADMIN (decisión del
   * 2026-10-21), que la ruta decide con el código {@code llm.course-ai.write};
   * un servicio conserva la regla que tenía.
   * @param courseId curso sobre el que se exige el permiso.
   * @param serviceRule autorización vigente para servicios.
   * @return la identidad del llamador autorizado.
   */
  public CallerIdentity requireCourseAiAdmin(UUID courseId, Supplier<CallerIdentity> serviceRule) {
    requireCourseOrganization(courseId);
    Optional<CallerIdentity> user = GatewayUserSupport.gatewayUser();
    if (user.isEmpty()) {
      CallerIdentity actor = serviceRule.get();
      requireCourseMutation(courseId, actor);
      return actor;
    }
    // El código de la ruta vale para toda la organización: sin este control,
    // quien lo tenga cambia la IA de cualquier curso sin ser su administrador.
    if (!administration.holds()) {
      throw LlmErrorCode.FORBIDDEN.exception(
          "Solo un ADMIN cambia la IA de la plataforma en un curso", courseParams(courseId));
    }
    return user.get();
  }

  /** Exige docente activo con los roles reales (PROFESSOR, GESTOR, lectura).
   * El ADMIN del Gateway con su sesión opera cualquier curso.
   * @param courseId curso sobre el que se exige el rol.
   * @param actor identidad del llamador.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     403 si el actor no es docente activo del curso. */
  @Override
  public void requireCourseTeacher(UUID courseId, CallerIdentity actor) {
    requireDelegatedPermission(courseId, actor);
    if (courseId != null && isGatewayAdmin(actor)) {
      return;
    }
    if (courseId == null
        || actor == null
        || actor.delegatedUserId() == null
        || !memberships
            .membership(courseId, actor.delegatedUserId(), actor)
            .isActiveCourseTeacher()) {
      throw LlmErrorCode.LLM_COURSE_NOT_TEACHER.exception(
          "El actor no puede administrar este curso", courseParams(courseId));
    }
  }

  /** Exige que el actor opere el generador: docente activo, no de solo lectura.
   * Al usuario del Gateway solo se lo exime con require-membership=false.
   * @param courseId curso sobre el que se exige el rol.
   * @param actor identidad del llamador.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     403 si el actor no puede operar el generador. */
  public void requireGenerationTeacher(UUID courseId, CallerIdentity actor) {
    requireDelegatedPermission(courseId, actor);
    if (!requireMembership && actor != null && actor.user()) {
      return;
    }
    if (courseId == null
        || actor == null
        || actor.delegatedUserId() == null
        || !memberships
            .membership(courseId, actor.delegatedUserId(), actor)
            .isActiveGenerationTeacher()) {
      throw LlmErrorCode.LLM_COURSE_NOT_TEACHER.exception(
          "El actor no puede administrar este curso", courseParams(courseId));
    }
  }

  /** Exige que el actor sea docente activo y tenga permiso de escritura.
   * El ADMIN del Gateway con su sesión también escribe en cualquier curso.
   * @param courseId curso sobre el que se exige el permiso.
   * @param actor identidad del llamador.
   * @throws ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException
   *     403 si el actor no puede mutar el curso. */
  @Override
  public void requireCourseMutation(UUID courseId, CallerIdentity actor) {
    requireDelegatedPermission(courseId, actor);
    if (courseId != null && isGatewayAdmin(actor)) {
      return;
    }
    if (courseId == null
        || actor == null
        || actor.delegatedUserId() == null
        || !memberships.membership(courseId, actor.delegatedUserId(), actor).canMutate()) {
      throw LlmErrorCode.FORBIDDEN.exception(
          "El actor no tiene permisos de escritura en este curso", courseParams(courseId));
    }
  }

  private static Map<String, Object> courseParams(UUID courseId) {
    return courseId == null ? Map.of() : Map.of("courseId", courseId.toString());
  }

  /** Autoriza chat, sin abrir administración documental a estudiantes.
   * @param courseId cohorte consultada
   * @param learnerId sujeto del chat
   * @param actor identidad ya autenticada
   * @return true únicamente para un estudiante activo que consulta por sí mismo */
  public boolean requireRagParticipant(UUID courseId, UUID learnerId, CallerIdentity actor) {
    requireDelegatedPermission(courseId, actor);
    return RagParticipantAuthorization.require(courseId, learnerId, actor, memberships, isGatewayAdmin(actor));
  }

  /**
   * Solo cuenta el ADMIN del request en curso: el actor tiene que ser ese
   * mismo usuario del Gateway, así un worker o un servicio no hereda el rol.
   *
   * @param actor identidad del llamador.
   * @return si el actor es el usuario ADMIN que hace el request.
   */
  private boolean isGatewayAdmin(CallerIdentity actor) {
    if (actor == null || !actor.user() || actor.delegatedUserId() == null) {
      return false;
    }
    return administration.holds()
        && GatewayUserSupport.gatewayUser()
            .map(user -> actor.delegatedUserId().equals(user.delegatedUserId()))
            .orElse(false);
  }

  private void requireCourseOrganization(UUID courseId) {
    if (organizations.isMultiOrgEnabled()) {
      UUID organization = organizations.requireOrganizationId();
      if (courseId == null || owners.find(courseId).filter(organization::equals).isEmpty()) {
        throw new OrganizationScopeUnavailableException();
      }
    }
  }

  /** Checks the organization and person delegation without adding a membership requirement.
   * @param courseId target cohort
   * @param actor service or person already authenticated by the route */
  public void requireDelegatedPermission(UUID courseId, CallerIdentity actor) {
    requireCourseOrganization(courseId);
    if (delegatedPermissions != null) {
      delegatedPermissions.require(actor);
    }
  }
}
