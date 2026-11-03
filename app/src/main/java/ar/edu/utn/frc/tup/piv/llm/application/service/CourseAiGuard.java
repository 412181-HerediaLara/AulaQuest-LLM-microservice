package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.platform.PlatformAiProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationDependencyUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.PlatformAuthoringScope;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.lang.Nullable;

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

  /** Telemetría; ausente solo en constructores de pruebas. */
  private final GuardDecisionMetrics metrics;

  /** IA de la plataforma; {@code null} en pruebas, donde su alcance no gasta. */
  private final PlatformAiProperties platformAi;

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
  public CourseAiGuard(
      CourseAiModePort modesParam,
      CourseCalibrationPermissionPort calibrationPermissionsParam,
      InProcessEmbeddings inProcessEmbeddingsParam) {
    this(modesParam, calibrationPermissionsParam, inProcessEmbeddingsParam, null);
  }

  /** Sin IA de plataforma: el alcance de plataforma no gasta.
   * @param modesParam modo de IA de Cursos
   * @param calibrationPermissionsParam permisos de calibración
   * @param inProcessEmbeddingsParam detector de embeddings locales
   * @param metricsParam métricas de decisiones */
  public CourseAiGuard(CourseAiModePort modesParam,
      CourseCalibrationPermissionPort calibrationPermissionsParam,
      InProcessEmbeddings inProcessEmbeddingsParam, @Nullable GuardDecisionMetrics metricsParam) {
    this(modesParam, calibrationPermissionsParam, inProcessEmbeddingsParam, metricsParam, null);
  }

  /** @param modesParam modo de IA de Cursos
   * @param calibrationPermissionsParam permisos de calibración
   * @param inProcessEmbeddingsParam detector de embeddings locales
   * @param metricsParam métricas de decisiones
   * @param platformAiParam IA de la plataforma, que decide el modo de su alcance */
  @Autowired
  public CourseAiGuard(CourseAiModePort modesParam,
      CourseCalibrationPermissionPort calibrationPermissionsParam,
      InProcessEmbeddings inProcessEmbeddingsParam, @Nullable GuardDecisionMetrics metricsParam,
      @Nullable PlatformAiProperties platformAiParam) {
    this.modes = modesParam;
    this.calibrationPermissions = calibrationPermissionsParam;
    this.inProcessEmbeddings = inProcessEmbeddingsParam;
    this.metrics = metricsParam;
    this.platformAi = platformAiParam;
  }

  private boolean platformEnabled() {
    return platformAi != null && platformAi.isEnabled();
  }

  /** {@code true} solo con {@code AI_ENABLED}; con {@code null}, {@code UNKNOWN}
   * o una falla del puerto devuelve {@code false} sin lanzar.
   * @param courseCohortId identificador de la cohorte
   * @return true solo con {@code AI_ENABLED} */
  public boolean allows(UUID courseCohortId) {
    CourseAiMode mode = modeOf(courseCohortId);
    boolean allowed = mode.allowsAiSpend();
    decision(mode, "ai", allowed ? "ALLOWED" : "BLOCKED");
    return allowed;
  }

  /** Modo de IA de la cohorte, sin propagar fallas del puerto. Es el estado
   * resuelto que necesitan los dominios que distinguen {@code NO_AI} de
   * {@code UNKNOWN} (p. ej. el motivo de degradación de la moderación).
   * @param courseCohortId identificador de la cohorte
   * @return {@code UNKNOWN} sin cohorte o si Courses no responde */
  public CourseAiMode modeOf(UUID courseCohortId) {
    if (courseCohortId == null) {
      return CourseAiMode.UNKNOWN;
    }
    if (PlatformAuthoringScope.isPlatform(courseCohortId)) {
      return platformEnabled() ? CourseAiMode.AI_ENABLED : CourseAiMode.NO_AI;
    }
    try {
      CourseAiMode current = modes.modeOf(courseCohortId);
      return current == null ? CourseAiMode.UNKNOWN : current;
    } catch (RuntimeException e) {
      return CourseAiMode.UNKNOWN;
    }
  }

  /** Permiso de calibración: si Cursos no responde, {@code UNAVAILABLE} aunque
   * ai_enabled esté cacheado.
   * @param courseCohortId identificador de la cohorte
   * @return el permiso de calibración; nunca lanza */
  public CalibrationPermission calibrationPermission(UUID courseCohortId) {
    if (courseCohortId == null) {
      return CalibrationPermission.UNAVAILABLE;
    }
    if (PlatformAuthoringScope.isPlatform(courseCohortId)) {
      return platformEnabled() ? CalibrationPermission.ALLOWED : CalibrationPermission.DENIED;
    }
    try {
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
    CourseAiMode mode = modeOf(courseCohortId);
    boolean allowed = mode.allowsAiSpend();
    AiCallDomain capability = domain == null ? AiCallDomain.UNATTRIBUTED : domain;
    decision(mode, capability.wire(), allowed ? "ALLOWED" : "BLOCKED");
    if (!allowed) {
      throw new CourseAiDisabledException(courseCohortId, domain);
    }
  }

  /** El RAG corre con IA y, con embeddings ONNX local, también sin IA confirmada
   * e incluso con {@code UNKNOWN}: no gasta. Sin embeddings locales, {@code UNKNOWN}
   * sigue fail-closed.
   * @param courseCohortId identificador de la cohorte
   * @return true si el RAG de la cohorte puede vectorizar */
  public boolean allowsRag(UUID courseCohortId) {
    return ragAccess(courseCohortId) != RagAccess.BLOCKED;
  }

  /** Acceso al RAG de la cohorte. Lee el modo una sola vez para que una
   * respuesta no mezcle dos estados distintos si Courses cambia en el medio.
   * El camino con IA tiene prioridad: que el embedding sea local no debe
   * apagar la generación de un curso que sí usa IA.
   * @param courseCohortId identificador de la cohorte
   * @return el acceso vigente; {@code BLOCKED} si no corresponde vectorizar */
  public RagAccess ragAccess(UUID courseCohortId) {
    CourseAiMode current = modeOf(courseCohortId);
    if (current.allowsAiSpend()) {
      decision(current, "rag", "ALLOWED");
      return RagAccess.AI_ENABLED;
    }
    if (inProcessEmbeddings != null && inProcessEmbeddings.forCourse(courseCohortId)) {
      decision(current, "rag", "IN_PROCESS");
      return RagAccess.IN_PROCESS;
    }
    decision(current, "rag", "BLOCKED");
    return RagAccess.BLOCKED;
  }

  private void decision(CourseAiMode mode, String capability, String outcome) {
    if (metrics != null) {
      metrics.record(mode, capability, outcome);
    }
  }

  /** Formas de acceso al RAG según el modo del curso y su función embedding. */
  public enum RagAccess {
    /** La cohorte usa IA: camino con embeddings y modelo. */
    AI_ENABLED,
    /** Cohorte sin IA confirmada o {@code UNKNOWN} con embeddings en proceso
     * (sin costo ni modelo). */
    IN_PROCESS,
    /** Sin acceso: embeddings externos en una cohorte sin IA confirmada. */
    BLOCKED
  }

  /** Como {@link #allowsRag(UUID)}, pero lanza si no corresponde.
   * @param courseCohortId identificador de la cohorte a verificar
   * @throws CourseAiDisabledException si {@link #allowsRag(UUID)} devuelve false */
  public void requireRag(UUID courseCohortId) {
    requireRag(ragAccess(courseCohortId), courseCohortId);
  }

  /** Lanza si un acceso ya resuelto no permite vectorizar, sin volver a
   * consultar el modo (evita mezclar dos lecturas en la misma request).
   * @param access acceso resuelto por {@link #ragAccess(UUID)}
   * @param courseCohortId identificador de la cohorte
   * @throws CourseAiDisabledException si {@code access} es {@link RagAccess#BLOCKED} */
  public void requireRag(RagAccess access, UUID courseCohortId) {
    if (access == RagAccess.BLOCKED) {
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
   * RAG en proceso (sin costo), validados contra la cohorte: {@code UNKNOWN}
   * sigue fallando cerrado.
   * @param attribution atribución de la llamada; {@code null} usa el alcance actual
   * @param provider proveedor de la llamada, o {@code null} si no se conoce
   * @throws CourseAiDisabledException si la cohorte no puede vectorizar */
  public void requireForCall(AiCallAttribution attribution, String provider) {
    AiCallAttribution effective =
        attribution != null && attribution.courseCohortId() != null
            ? attribution
            : AiCallScope.current();
    UUID course = effective.courseCohortId();
    if (course == null) {
      return;
    }
    if (effective.domain() == AiCallDomain.RAG
        && InProcessEmbeddings.PROVIDER.equals(provider)) {
      requireRag(course);
      return;
    }
    if (AiCallScope.isCalibrationAuthoring()) {
      requireCalibrationNotRevoked(course, effective.domain());
      return;
    }
    requireAi(course, effective.domain());
  }
}
