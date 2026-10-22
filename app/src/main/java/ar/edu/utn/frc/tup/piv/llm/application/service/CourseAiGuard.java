package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Guarda de aplicación que decide si un curso/cohorte puede consumir IA.
 * Consulta {@link CourseAiModePort} en cada llamada; sin caché propia
 * (la de 60 s de {@code GatewayCourseAiEnabledClient} es suficiente).
 * Para calibración usa además {@link CourseCalibrationPermissionPort}, que
 * distingue el rechazo de la imposibilidad de verificar el permiso.
 */
@Service
public class CourseAiGuard {

  /** Puerto de salida para consultar el modo de IA de la cohorte. */
  private final CourseAiModePort modes;

  /** Puerto de salida para consultar el permiso de calibración. */
  private final CourseCalibrationPermissionPort calibrationPermissions;

  /** Detector de embeddings en proceso; {@code null} los trata como externos. */
  private final InProcessEmbeddings inProcessEmbeddings;

  /**
   * Constructor de compatibilidad: sin fuente de permiso de calibración,
   * cualquier consulta de calibración queda denegada.
   *
   * @param modesParam puerto hacia el dato de modo de IA por cohorte
   */
  public CourseAiGuard(CourseAiModePort modesParam) {
    this(modesParam, courseCohortId -> CalibrationPermission.DENIED);
  }

  /**
   * Sin detector de embeddings locales: el RAG sigue el modo de IA del curso.
   *
   * @param modesParam puerto hacia el dato de modo de IA por cohorte
   * @param calibrationPermissionsParam puerto hacia el permiso de calibración
   */
  public CourseAiGuard(
      CourseAiModePort modesParam,
      CourseCalibrationPermissionPort calibrationPermissionsParam) {
    this(modesParam, calibrationPermissionsParam, null);
  }

  /**
   * @param modesParam puerto hacia el dato de modo de IA por cohorte
   * @param calibrationPermissionsParam puerto hacia el permiso de calibración
   * @param inProcessEmbeddingsParam detector de embeddings locales, o null
   */
  @Autowired
  public CourseAiGuard(
      CourseAiModePort modesParam,
      CourseCalibrationPermissionPort calibrationPermissionsParam,
      InProcessEmbeddings inProcessEmbeddingsParam) {
    this.modes = modesParam;
    this.calibrationPermissions = calibrationPermissionsParam;
    this.inProcessEmbeddings = inProcessEmbeddingsParam;
  }

  /** {@code true} solo con {@code AI_ENABLED}; con {@code null}, {@code UNKNOWN}
   * o una falla del puerto devuelve {@code false} sin lanzar.
   * @param courseCohortId identificador de la cohorte
   * @return true solo con {@code AI_ENABLED} */
  public boolean allows(UUID courseCohortId) {
    return mode(courseCohortId).allowsAiSpend();
  }

  /** Modo de IA de la cohorte, sin propagar fallas del puerto.
   * @param courseCohortId identificador de la cohorte
   * @return {@code UNKNOWN} sin cohorte o si Courses no responde */
  private CourseAiMode mode(UUID courseCohortId) {
    if (courseCohortId == null) {
      return CourseAiMode.UNKNOWN;
    }
    try {
      return modes.modeOf(courseCohortId);
    } catch (RuntimeException e) {
      return CourseAiMode.UNKNOWN;
    }
  }

  /** Permiso de calibración: si Cursos no responde, {@code UNAVAILABLE} aunque
   * ai_enabled esté cacheado; una cohorte forzada por demo calibra sin consultarlo.
   * @param courseCohortId identificador de la cohorte
   * @return el permiso de calibración; nunca lanza */
  public CalibrationPermission calibrationPermission(UUID courseCohortId) {
    if (courseCohortId == null) {
      return CalibrationPermission.UNAVAILABLE;
    }
    try {
      if (modes.forcesAi(courseCohortId)) {
        return CalibrationPermission.ALLOWED;
      }
      CalibrationPermission permission = calibrationPermissions.permissionOf(courseCohortId);
      return permission == null ? CalibrationPermission.UNAVAILABLE : permission;
    } catch (RuntimeException e) {
      return CalibrationPermission.UNAVAILABLE;
    }
  }

  /**
   * Verifica que la cohorte tenga IA habilitada y lanza si no la tiene.
   *
   * @param courseCohortId identificador de la cohorte a verificar
   * @param domain         dominio funcional de la llamada
   * @throws CourseAiDisabledException si {@link #allows(UUID)} devuelve false
   */
  public void requireAi(UUID courseCohortId, AiCallDomain domain) {
    if (!allows(courseCohortId)) {
      throw new CourseAiDisabledException(courseCohortId, domain);
    }
  }

  /** El RAG (ingesta, indexado y búsqueda) corre en todo curso con IA y, si sus
   * embeddings son ONNX local, también en una cohorte <b>confirmada</b> sin IA:
   * no gasta y el material queda listo para cuando el curso pase a tener IA.
   * {@code UNKNOWN} (Courses no respondió o la cohorte no existe) sigue fallando
   * cerrado: ante la duda no se vectoriza.
   * @param courseCohortId identificador de la cohorte
   * @return true si el RAG de la cohorte puede vectorizar */
  public boolean allowsRag(UUID courseCohortId) {
    CourseAiMode current = mode(courseCohortId);
    return current.allowsAiSpend()
        || (current == CourseAiMode.NO_AI
            && inProcessEmbeddings != null
            && inProcessEmbeddings.forCourse(courseCohortId));
  }

  /** Como {@link #allowsRag(UUID)}, pero lanza si no corresponde.
   * @param courseCohortId identificador de la cohorte a verificar
   * @throws CourseAiDisabledException si {@link #allowsRag(UUID)} devuelve false */
  public void requireRag(UUID courseCohortId) {
    if (!allowsRag(courseCohortId)) {
      throw new CourseAiDisabledException(courseCohortId, AiCallDomain.RAG);
    }
  }

  /** Verifica que la cohorte pueda calibrar y lanza según el estado de Cursos.
   * @param courseCohortId identificador de la cohorte a verificar
   * @param domain dominio funcional de la llamada
   * @throws CourseAiDisabledException si Cursos deniega el permiso
   * @throws CourseCohortNotFoundException si la cohorte no existe
   * @throws CalibrationDependencyUnavailableException si no se pudo verificar */
  public void requireCalibration(UUID courseCohortId, AiCallDomain domain) {
    switch (calibrationPermission(courseCohortId)) {
      case ALLOWED -> {
        // La cohorte puede gastar IA en calibración.
      }
      case DENIED -> throw new CourseAiDisabledException(courseCohortId, domain);
      case NOT_FOUND -> throw new CourseCohortNotFoundException(courseCohortId);
      case UNAVAILABLE -> throw new CalibrationDependencyUnavailableException(courseCohortId);
      default -> throw new CalibrationDependencyUnavailableException(courseCohortId);
    }
  }

  /** Re-verifica una corrida ya autorizada: corta solo si Cursos retiró el permiso
   * o la cohorte no existe; una caída de Cursos no pierde el gasto ya hecho.
   * @param courseCohortId identificador de la cohorte de la corrida
   * @param domain dominio funcional de la llamada
   * @throws CourseAiDisabledException si Cursos retiró el permiso
   * @throws CourseCohortNotFoundException si la cohorte dejó de existir */
  public void requireCalibrationNotRevoked(UUID courseCohortId, AiCallDomain domain) {
    switch (calibrationPermission(courseCohortId)) {
      case DENIED -> throw new CourseAiDisabledException(courseCohortId, domain);
      case NOT_FOUND -> throw new CourseCohortNotFoundException(courseCohortId);
      default -> {
        // ALLOWED, o UNAVAILABLE en una corrida que ya se autorizó al empezar.
      }
    }
  }

  /** Corta si la atribución (o, sin curso, el alcance actual) es de un curso sin IA.
   * @param attribution atribución de la llamada; {@code null} usa el alcance actual */
  public void requireForCall(AiCallAttribution attribution) {
    requireForCall(attribution, null);
  }

  /** Como {@link #requireForCall(AiCallAttribution)}, salvo los embeddings del
   * RAG en proceso: no salen del servicio ni cuestan, y corren aunque el curso
   * no tenga IA (ver {@link #allowsRag(UUID)}).
   * @param attribution atribución de la llamada; {@code null} usa el alcance actual
   * @param provider proveedor de la llamada, o {@code null} si no se conoce */
  public void requireForCall(AiCallAttribution attribution, String provider) {
    AiCallAttribution effective =
        attribution != null && attribution.courseCohortId() != null
            ? attribution
            : AiCallScope.current();
    UUID course = effective.courseCohortId();
    if (course == null
        || (effective.domain() == AiCallDomain.RAG
            && InProcessEmbeddings.PROVIDER.equals(provider))) {
      return;
    }
    requireAi(course, effective.domain());
  }
}
