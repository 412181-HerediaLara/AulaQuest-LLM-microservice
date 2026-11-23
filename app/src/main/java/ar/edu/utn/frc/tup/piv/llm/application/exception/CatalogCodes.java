package ar.edu.utn.frc.tup.piv.llm.application.exception;

import java.util.List;
import java.util.Map;

/**
 * Códigos del catálogo que la capa de aplicación puede lanzar. Replican los
 * nombres de {@code LlmErrorCode}, que vive en el adaptador web y por eso no
 * es accesible desde acá; un test mantiene ambas listas alineadas.
 */
public final class CatalogCodes {

  /** Cuerpo o parámetros inválidos. */
  public static final String VALIDATION_ERROR = "VALIDATION_ERROR";
  /** Campo obligatorio ausente. */
  public static final String VALIDATION_REQUIRED = "VALIDATION_REQUIRED";
  /** Valor fuera de rango. */
  public static final String VALIDATION_OUT_OF_RANGE = "VALIDATION_OUT_OF_RANGE";
  /** El cambio choca con el estado actual del recurso (409 genérico). */
  public static final String CONFLICT = "CONFLICT";
  /** Valor con un formato inválido. */
  public static final String VALIDATION_INVALID_FORMAT = "VALIDATION_INVALID_FORMAT";
  /** Valor no permitido. */
  public static final String VALIDATION_INVALID_VALUE = "VALIDATION_INVALID_VALUE";
  /** Valor más largo que el máximo. */
  public static final String VALIDATION_TOO_LONG = "VALIDATION_TOO_LONG";
  /** Un valor aparece repetido en un campo que no lo admite. */
  public static final String VALIDATION_DUPLICATE = "VALIDATION_DUPLICATE";
  /** Permiso insuficiente. */
  public static final String FORBIDDEN = "FORBIDDEN";
  /** Dependencia caída. */
  public static final String SERVICE_UNAVAILABLE = "SERVICE_UNAVAILABLE";
  /** Dependencia con respuesta ilegible o inesperada. */
  public static final String BAD_GATEWAY = "BAD_GATEWAY";
  /** La nota ya fue apelada. */
  public static final String LLM_APPEAL_ALREADY_EXISTS = "LLM_APPEAL_ALREADY_EXISTS";
  /** Venció el plazo para apelar. */
  public static final String LLM_APPEAL_WINDOW_EXPIRED = "LLM_APPEAL_WINDOW_EXPIRED";
  /** La apelación ya fue resuelta. */
  public static final String LLM_APPEAL_ALREADY_RESOLVED = "LLM_APPEAL_ALREADY_RESOLVED";
  /** La nota no tiene apelación para resolver. */
  public static final String LLM_APPEAL_NOT_FOUND_FOR_GRADE = "LLM_APPEAL_NOT_FOUND_FOR_GRADE";
  /** La nota está retenida en revisión: no se puede apelar ni auditar. */
  public static final String LLM_GRADE_UNDER_REVIEW = "LLM_GRADE_UNDER_REVIEW";
  /** La duda de la IA ya se resolvió o se liberó por vencimiento. */
  public static final String LLM_DOUBT_ALREADY_RELEASED = "LLM_DOUBT_ALREADY_RELEASED";
  /** Evaluación inexistente. */
  public static final String LLM_EVALUATION_NOT_FOUND = "LLM_EVALUATION_NOT_FOUND";

  /** Destinatario que no es alumno activo del curso. */
  public static final String LLM_STUDENT_NOT_ACTIVE = "LLM_STUDENT_NOT_ACTIVE";
  /** La key propia del alumno para el asistente no sirve. */
  public static final String LLM_STUDENT_KEY = "LLM_STUDENT_KEY";
  /** BYOK policy or limit. */
  public static final String LLM_ASSISTANT_TOKEN_CAP_REACHED = "LLM_ASSISTANT_TOKEN_CAP_REACHED";
  /** Classifier unavailable for the Socratic assistant. */
  public static final String LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE = "LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE";
  /** BYOK policy or limit. */
  public static final String LLM_FUNCTION_DISABLED = "LLM_FUNCTION_DISABLED";
  /** BYOK policy or limit. */
  public static final String LLM_FUNCTION_TEACHER_KEY_ONLY = "LLM_FUNCTION_TEACHER_KEY_ONLY";
  /** BYOK policy or limit. */
  public static final String LLM_FUNCTION_MODERATOR_UNAVAILABLE = "LLM_FUNCTION_MODERATOR_UNAVAILABLE";
  /** BYOK policy or limit. */
  public static final String LLM_STUDENT_KEY_RATE_LIMITED = "LLM_STUDENT_KEY_RATE_LIMITED";

  /** El actor no es docente ni administra el curso. */
  public static final String LLM_COURSE_NOT_TEACHER = "LLM_COURSE_NOT_TEACHER";
  /** Identidad delegada ausente o inconsistente. */
  public static final String LLM_DELEGATED_IDENTITY_INVALID = "LLM_DELEGATED_IDENTITY_INVALID";
  /** Vista de consumo por usuario deshabilitada. */
  public static final String LLM_CONSUMPTION_VIEW_DISABLED = "LLM_CONSUMPTION_VIEW_DISABLED";
  /** La conversación no pertenece al curso. */
  public static final String LLM_CONVERSATION_COURSE_MISMATCH = "LLM_CONVERSATION_COURSE_MISMATCH";
  /** Conversación inexistente. */
  public static final String LLM_CONVERSATION_NOT_FOUND = "LLM_CONVERSATION_NOT_FOUND";
  /** Archivo de fuente inválido. */
  public static final String LLM_RAG_INVALID_SOURCE_FILE = "LLM_RAG_INVALID_SOURCE_FILE";
  /** El golden set pide versiones que no están publicadas. */
  public static final String LLM_GOLDEN_SET_VERSIONS_NOT_PUBLISHED =
      "LLM_GOLDEN_SET_VERSIONS_NOT_PUBLISHED";
  /** Mención idempotente todavía en curso. */
  public static final String LLM_AGENT_MENTION_IN_PROGRESS = "LLM_AGENT_MENTION_IN_PROGRESS";
  /** Intento de manipulación bloqueado por el guardarraíl. */
  public static final String LLM_AGENT_GUARDRAIL_BLOCKED = "LLM_AGENT_GUARDRAIL_BLOCKED";
  /** El alumno no eligió ninguna fuente que tenga disponible en el chat del agente. */
  public static final String LLM_AGENT_CHAT_NO_SOURCES = "LLM_AGENT_CHAT_NO_SOURCES";
  /** El alumno ya tiene el máximo de fuentes propias en el cuaderno. */
  public static final String LLM_NOTEBOOK_SOURCE_LIMIT_REACHED = "LLM_NOTEBOOK_SOURCE_LIMIT_REACHED";
  /** La fuente del cuaderno no existe o es de otro alumno. */
  public static final String LLM_NOTEBOOK_SOURCE_NOT_FOUND = "LLM_NOTEBOOK_SOURCE_NOT_FOUND";
  /** La fuente del cuaderno no se puede reintentar. */
  public static final String LLM_NOTEBOOK_SOURCE_NOT_RETRYABLE = "LLM_NOTEBOOK_SOURCE_NOT_RETRYABLE";
  /** El archivo o la dirección no se pueden usar como fuente del cuaderno. */
  public static final String LLM_NOTEBOOK_UNSUPPORTED_SOURCE = "LLM_NOTEBOOK_UNSUPPORTED_SOURCE";
  /** El archivo pesa más que el máximo del cuaderno. */
  public static final String LLM_NOTEBOOK_FILE_TOO_LARGE = "LLM_NOTEBOOK_FILE_TOO_LARGE";
  /** El alumno ya tiene el máximo de archivos propios que fijó el curso. */
  public static final String LLM_NOTEBOOK_FILE_LIMIT_REACHED = "LLM_NOTEBOOK_FILE_LIMIT_REACHED";
  /** El alumno usó todas las interacciones del período en el cuaderno. */
  public static final String LLM_NOTEBOOK_INTERACTION_LIMIT_REACHED = "LLM_NOTEBOOK_INTERACTION_LIMIT_REACHED";
  /** La key del alumno falló al responder en el cuaderno: no cae a otra key. */
  public static final String LLM_STUDENT_KEY_FAILED = "LLM_STUDENT_KEY_FAILED";
  /** La misma pregunta del cuaderno ya se está respondiendo. */
  public static final String LLM_NOTEBOOK_TURN_IN_PROGRESS = "LLM_NOTEBOOK_TURN_IN_PROGRESS";
  /** La pregunta del cuaderno se canceló: no se procesa. */
  public static final String LLM_NOTEBOOK_TURN_CANCELLED = "LLM_NOTEBOOK_TURN_CANCELLED";
  /** La pregunta del cuaderno ya terminó: no se puede cancelar. */
  public static final String LLM_NOTEBOOK_TURN_ALREADY_COMPLETED = "LLM_NOTEBOOK_TURN_ALREADY_COMPLETED";
  /** El docente o la organización apagaron el resumen en PDF. */
  public static final String LLM_NOTEBOOK_PDF_DISABLED = "LLM_NOTEBOOK_PDF_DISABLED";
  /** El alumno ya tiene un PDF en preparación en el curso. */
  public static final String LLM_NOTEBOOK_PDF_IN_PROGRESS = "LLM_NOTEBOOK_PDF_IN_PROGRESS";
  /** El PDF todavía no está listo para descargar. */
  public static final String LLM_NOTEBOOK_PDF_NOT_READY = "LLM_NOTEBOOK_PDF_NOT_READY";
  /** El resumen no tiene plan, o el plan no tiene fuentes elegidas. */
  public static final String LLM_NOTEBOOK_PLAN_EMPTY = "LLM_NOTEBOOK_PLAN_EMPTY";
  /** El plan cambió desde que el alumno lo leyó. */
  public static final String LLM_NOTEBOOK_PLAN_VERSION_CONFLICT = "LLM_NOTEBOOK_PLAN_VERSION_CONFLICT";
  /** Solo se retoca el plan del último resumen de la conversación. */
  public static final String LLM_NOTEBOOK_PLAN_NOT_LATEST = "LLM_NOTEBOOK_PLAN_NOT_LATEST";
  /** Cuota diaria o tope por desafío agotado. */
  public static final String LLM_QUOTA_EXCEEDED = "LLM_QUOTA_EXCEEDED";
  /** Presupuesto de calibración excedido. */
  public static final String CALIBRATION_BUDGET_EXCEEDED = "CALIBRATION_BUDGET_EXCEEDED";
  /** Una dependencia de calibración no responde. */
  public static final String CALIBRATION_DEPENDENCY_FAILURE = "CALIBRATION_DEPENDENCY_FAILURE";
  /** Recurso de calibración no disponible (oculta existencia). */
  public static final String CALIBRATION_RESOURCE_NOT_FOUND = "CALIBRATION_RESOURCE_NOT_FOUND";
  /** La credencial del proveedor no está activa. */
  public static final String LLM_CREDENTIAL_NOT_ACTIVE = "LLM_CREDENTIAL_NOT_ACTIVE";
  /** El modelo candidato no existe o está deshabilitado. */
  public static final String LLM_CANDIDATE_NOT_FOUND = "LLM_CANDIDATE_NOT_FOUND";
  /** El candidato no cumple los requisitos para activarse. */
  public static final String LLM_CANDIDATE_NOT_ACTIVATABLE = "LLM_CANDIDATE_NOT_ACTIVATABLE";
  /** El modelo no está habilitado en este servidor. */
  public static final String LLM_MODEL_NOT_ENABLED = "LLM_MODEL_NOT_ENABLED";
  /** La skill origen de la clonación no existe. */
  public static final String LLM_SKILL_ORIGIN_NOT_FOUND = "LLM_SKILL_ORIGIN_NOT_FOUND";
  /** La skill origen de la clonación no es pública. */
  public static final String LLM_SKILL_SOURCE_NOT_PUBLIC = "LLM_SKILL_SOURCE_NOT_PUBLIC";
  /** La clave destino de la clonación ya está en uso. */
  public static final String LLM_SKILL_TARGET_ALREADY_EXISTS = "LLM_SKILL_TARGET_ALREADY_EXISTS";
  /** Versión de skill inexistente. */
  public static final String SKILL_VERSION_NOT_FOUND = "SKILL_VERSION_NOT_FOUND";
  /** Idempotency-Key usada con otro contenido. */
  public static final String LLM_IDEMPOTENCY_KEY_REUSED = "LLM_IDEMPOTENCY_KEY_REUSED";
  /** El pedido original con esa clave de idempotencia sigue en curso. */
  public static final String LLM_REQUEST_IN_PROGRESS = "LLM_REQUEST_IN_PROGRESS";
  /** El borrador ya tiene una corrida con otro modelo. */
  public static final String CALIBRATION_DRAFT_RUN_MODEL_MISMATCH =
      "CALIBRATION_DRAFT_RUN_MODEL_MISMATCH";
  /** La revisión del borrador de calibración cambió. */
  public static final String CALIBRATION_DRAFT_REVISION_CONFLICT =
      "CALIBRATION_DRAFT_REVISION_CONFLICT";
  /** No hay un usuario delegado que firme la operación. */
  public static final String CALIBRATION_CALLER_NOT_FOUND = "CALIBRATION_CALLER_NOT_FOUND";
  /** La rúbrica o el golden set elegidos no están publicados en el curso. */
  public static final String CALIBRATION_RESOURCE_NOT_ELIGIBLE =
      "CALIBRATION_RESOURCE_NOT_ELIGIBLE";
  /** Faltan la rúbrica o el golden set institucionales publicados. */
  public static final String LLM_INSTITUTIONAL_RESOURCES_NOT_PUBLISHED =
      "LLM_INSTITUTIONAL_RESOURCES_NOT_PUBLISHED";
  /** No hay perfil de calibración institucional configurado. */
  public static final String LLM_INSTITUTIONAL_PROFILE_NOT_CONFIGURED =
      "LLM_INSTITUTIONAL_PROFILE_NOT_CONFIGURED";
  /** No hay un modelo candidato seleccionado para calibrar. */
  public static final String LLM_CALIBRATION_TARGET_NOT_SELECTED =
      "LLM_CALIBRATION_TARGET_NOT_SELECTED";
  /** Falta el motivo de una verificación manual. */
  public static final String MANUAL_VERIFICATION_REASON_REQUIRED =
      "MANUAL_VERIFICATION_REASON_REQUIRED";
  /** Verificación inexistente. */
  public static final String VERIFICATION_NOT_FOUND = "VERIFICATION_NOT_FOUND";
  /** La ventana de verificación ya está abierta. */
  public static final String VERIFICATION_ALREADY_OPEN = "VERIFICATION_ALREADY_OPEN";
  /** Corrida histórica no reactivable. */
  public static final String HISTORICAL_CALIBRATION_NOT_REACTIVATABLE =
      "HISTORICAL_CALIBRATION_NOT_REACTIVATABLE";
  /** Sin deployment elegible calibrado. */
  public static final String CALIBRATED_PROVIDER_UNAVAILABLE = "CALIBRATED_PROVIDER_UNAVAILABLE";
  /** Precondición de reactivación no cumplida. */
  public static final String REACTIVATION_PRECONDITION_FAILED =
      "REACTIVATION_PRECONDITION_FAILED";
  /** Activación concurrente de calibración perdida. */
  public static final String CALIBRATION_ACTIVATION_CONFLICT = "CALIBRATION_ACTIVATION_CONFLICT";
  /** La corrida de calibración no existe. */
  public static final String CALIBRATION_RUN_NOT_FOUND = "CALIBRATION_RUN_NOT_FOUND";
  /** La corrida no tiene rúbrica o golden set. */
  public static final String CALIBRATION_RUN_TARGETS_MISSING = "CALIBRATION_RUN_TARGETS_MISSING";
  /** Faltan rúbrica o golden set en el borrador de calibración. */
  public static final String LLM_CALIBRATION_DRAFT_INCOMPLETE = "LLM_CALIBRATION_DRAFT_INCOMPLETE";
  /** El borrador de calibración ya no se puede editar. */
  public static final String LLM_CALIBRATION_DRAFT_NOT_EDITABLE =
      "LLM_CALIBRATION_DRAFT_NOT_EDITABLE";
  /** El texto o el motivo de la guía base del evaluador no es válido. */
  public static final String LLM_BASE_GUIDE_INVALID = "LLM_BASE_GUIDE_INVALID";
  /** La versión de la guía base del evaluador no existe. */
  public static final String LLM_BASE_GUIDE_VERSION_NOT_FOUND = "LLM_BASE_GUIDE_VERSION_NOT_FOUND";
  /**
   * Otra persona guardó la guía base del evaluador después de la versión que se
   * leyó.
   */
  public static final String LLM_BASE_GUIDE_VERSION_CONFLICT = "LLM_BASE_GUIDE_VERSION_CONFLICT";
  /** El cambio de la guía base toca el piso y falta la confirmación explícita. */
  public static final String LLM_BASE_GUIDE_FLOOR_CONFIRMATION_REQUIRED =
      "LLM_BASE_GUIDE_FLOOR_CONFIRMATION_REQUIRED";
  /** El curso no tiene una calibración activa para comparar. */
  public static final String LLM_SHADOW_NO_ACTIVE_CALIBRATION = "LLM_SHADOW_NO_ACTIVE_CALIBRATION";
  /** La rúbrica candidata es la activa del curso. */
  public static final String LLM_SHADOW_CANDIDATE_IS_ACTIVE = "LLM_SHADOW_CANDIDATE_IS_ACTIVE";
  /** El recurso ya no es un borrador. */
  public static final String LLM_RESOURCE_NOT_DRAFT = "LLM_RESOURCE_NOT_DRAFT";
  /** Solo una versión publicada puede originar una nueva versión. */
  public static final String LLM_VERSION_SOURCE_NOT_PUBLISHED = "LLM_VERSION_SOURCE_NOT_PUBLISHED";
  /** Ya hay una rúbrica activa del curso con ese nombre. */
  public static final String LLM_RUBRIC_NAME_TAKEN = "LLM_RUBRIC_NAME_TAKEN";
  /** Los criterios son iguales a los de otra rúbrica del curso. */
  public static final String LLM_RUBRIC_DUPLICATE_CONTENT = "LLM_RUBRIC_DUPLICATE_CONTENT";
  /** La versión nueva repite criterios, niveles y casos de su base. */
  public static final String LLM_RUBRIC_VERSION_UNCHANGED = "LLM_RUBRIC_VERSION_UNCHANGED";
  /** Se agotó el presupuesto mensual de IA de la plataforma. */
  public static final String LLM_PLATFORM_BUDGET_EXCEEDED = "LLM_PLATFORM_BUDGET_EXCEEDED";
  /** La versión institucional sobre la que se decide ya no es la vigente. */
  public static final String LLM_INSTITUTIONAL_OFFER_STALE = "LLM_INSTITUTIONAL_OFFER_STALE";
  /** Ya hay un golden set del curso con ese nombre. */
  public static final String LLM_GOLDEN_SET_NAME_TAKEN = "LLM_GOLDEN_SET_NAME_TAKEN";
  /** El recurso cambió mientras se publicaba. */
  public static final String LLM_RESOURCE_MODIFIED_DURING_PUBLISH =
      "LLM_RESOURCE_MODIFIED_DURING_PUBLISH";
  /** El recurso tiene usos vinculados y no se puede retirar. */
  public static final String LLM_RESOURCE_IN_USE = "LLM_RESOURCE_IN_USE";
  /** Las dimensiones de la rúbrica son inválidas. */
  public static final String LLM_RUBRIC_DIMENSIONS_INVALID = "LLM_RUBRIC_DIMENSIONS_INVALID";
  /** Los pesos de las dimensiones son inválidos. */
  public static final String LLM_RUBRIC_WEIGHTS_INVALID = "LLM_RUBRIC_WEIGHTS_INVALID";
  /** Las anclas de una dimensión son inválidas. */
  public static final String LLM_RUBRIC_ANCHORS_INVALID = "LLM_RUBRIC_ANCHORS_INVALID";
  /** La plantilla institucional publicada no existe. */
  public static final String LLM_RUBRIC_TEMPLATE_NOT_FOUND = "LLM_RUBRIC_TEMPLATE_NOT_FOUND";
  /** El golden set elegido no está publicado en el curso. */
  public static final String LLM_GOLDEN_SET_NOT_PUBLISHED = "LLM_GOLDEN_SET_NOT_PUBLISHED";
  /** El golden set tiene menos casos del mínimo requerido para calibrar. */
  public static final String LLM_CALIBRATION_GOLDEN_SET_TOO_SMALL =
      "LLM_CALIBRATION_GOLDEN_SET_TOO_SMALL";
  /** El golden set no tiene referencias humanas completas. */
  public static final String LLM_GOLDEN_SET_REFERENCES_INCOMPLETE =
      "LLM_GOLDEN_SET_REFERENCES_INCOMPLETE";
  /** El bundle de rúbrica asistida no cumple las reglas. */
  public static final String RUBRIC_BUNDLE_INVALID = "RUBRIC_BUNDLE_INVALID";
  /** El bundle de rúbrica usa una versión de esquema no admitida. */
  public static final String RUBRIC_BUNDLE_SCHEMA_UNSUPPORTED = "RUBRIC_BUNDLE_SCHEMA_UNSUPPORTED";
  /** Validaciones previas insuficientes seguidas: el asistente queda bloqueado. */
  public static final String EVALUATION_AUTHORING_BLOCKED = "EVALUATION_AUTHORING_BLOCKED";
  /** Ya hay un trabajo del asistente en curso para el usuario y el curso. */
  public static final String AUTHORING_JOB_ACTIVE = "AUTHORING_JOB_ACTIVE";
  /** La propuesta exige una validación previa suficiente y vigente. */
  public static final String AUTHORING_PREFLIGHT_REQUIRED = "AUTHORING_PREFLIGHT_REQUIRED";
  /** No hay modelo o capacidades para calibrar lo que se confirma. */
  public static final String AUTHORING_CALIBRATION_UNAVAILABLE = "AUTHORING_CALIBRATION_UNAVAILABLE";
  /** La rúbrica base del curso no existe. */
  public static final String LLM_BASELINE_RUBRIC_NOT_FOUND = "LLM_BASELINE_RUBRIC_NOT_FOUND";
  /** La rúbrica base del curso no está publicada. */
  public static final String LLM_BASELINE_RUBRIC_NOT_PUBLISHED =
      "LLM_BASELINE_RUBRIC_NOT_PUBLISHED";
  /** El overlay no tiene dimensiones propias para publicarse. */
  public static final String LLM_OVERLAY_NO_CUSTOM_DIMENSIONS = "LLM_OVERLAY_NO_CUSTOM_DIMENSIONS";
  /** La versión base del golden set no existe o no está publicada. */
  public static final String LLM_GOLDEN_SET_BASE_NOT_PUBLISHED =
      "LLM_GOLDEN_SET_BASE_NOT_PUBLISHED";
  /** El curso ya posee un golden set. */
  public static final String LLM_GOLDEN_SET_ALREADY_EXISTS = "LLM_GOLDEN_SET_ALREADY_EXISTS";
  /** La rúbrica origen del preset no es una rúbrica modular publicada del curso. */
  public static final String LLM_PRESET_SOURCE_RUBRIC_INVALID = "LLM_PRESET_SOURCE_RUBRIC_INVALID";
  /** La rúbrica y el golden set no pertenecen al mismo curso. */
  public static final String LLM_RESOURCES_COURSE_MISMATCH = "LLM_RESOURCES_COURSE_MISMATCH";
  /** La fila del lote de importación no puede modificarse. */
  public static final String LLM_IMPORT_ROW_NOT_EDITABLE = "LLM_IMPORT_ROW_NOT_EDITABLE";
  /** El lote de importación no puede validarse en su estado. */
  public static final String LLM_IMPORT_BATCH_NOT_VALIDATABLE = "LLM_IMPORT_BATCH_NOT_VALIDATABLE";
  /** El lote de importación no está listo para confirmarse. */
  public static final String LLM_IMPORT_BATCH_NOT_READY = "LLM_IMPORT_BATCH_NOT_READY";
  /** La fuente del RAG no existe. */
  public static final String LLM_RAG_DOCUMENT_NOT_FOUND = "LLM_RAG_DOCUMENT_NOT_FOUND";
  /** El modelo (deployment) elegido no existe. */
  public static final String LLM_DEPLOYMENT_NOT_FOUND = "LLM_DEPLOYMENT_NOT_FOUND";
  /** El modelo (deployment) elegido no está habilitado o su key no está activa. */
  public static final String LLM_DEPLOYMENT_DISABLED = "LLM_DEPLOYMENT_DISABLED";
  /** El modelo elegido es de otro curso, de otro docente o de la key de un curso. */
  public static final String LLM_DEPLOYMENT_FOREIGN_SCOPE = "LLM_DEPLOYMENT_FOREIGN_SCOPE";
  /** La función está apagada en la organización, ni siquiera con key personal. */
  public static final String LLM_FUNCTION_OFF = "LLM_FUNCTION_OFF";
  /** La función exige la key de un docente y el curso no tiene una activa. */
  public static final String LLM_FUNCTION_REQUIRES_TEACHER_KEY = "LLM_FUNCTION_REQUIRES_TEACHER_KEY";
  /** La key del docente no está disponible y no hay respaldo. */
  public static final String LLM_TEACHER_KEY_UNAVAILABLE = "LLM_TEACHER_KEY_UNAVAILABLE";
  /** El alumno llegó al tope de la key del docente y no hay respaldo. */
  public static final String LLM_TEACHER_KEY_STUDENT_CAP_REACHED = "LLM_TEACHER_KEY_STUDENT_CAP_REACHED";
  /** El curso agotó el tope de respaldo a la key de la organización. */
  public static final String LLM_FALLBACK_CAP_REACHED = "LLM_FALLBACK_CAP_REACHED";
  /** Una función de la que depende esta no está disponible. */
  public static final String LLM_FUNCTION_DEPENDENCY_UNAVAILABLE = "LLM_FUNCTION_DEPENDENCY_UNAVAILABLE";
  /** Falta aceptar los términos de uso de datos para activar la key. */
  public static final String LLM_PERSONAL_KEY_TERMS_REQUIRED = "LLM_PERSONAL_KEY_TERMS_REQUIRED";
  /** Reemplazar la key activa de otro docente exige confirmarlo. */
  public static final String LLM_PERSONAL_KEY_REPLACE_CONFIRMATION_REQUIRED = "LLM_PERSONAL_KEY_REPLACE_CONFIRMATION_REQUIRED";
  /** Quien pide no puede desactivar esta activación de key personal. */
  public static final String LLM_PERSONAL_KEY_DEACTIVATION_FORBIDDEN = "LLM_PERSONAL_KEY_DEACTIVATION_FORBIDDEN";
  /** La política de la función es inválida. */
  public static final String LLM_FUNCTION_POLICY_INVALID = "LLM_FUNCTION_POLICY_INVALID";
  /** Faltó confirmar las funciones que dependen de esta. */
  public static final String LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED = "LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED";
  /** No se puede activar el respaldo sin modelo asignado y habilitado. */
  public static final String LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL = "LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL";
  /** La función no admite el modo pedido. */
  public static final String LLM_FUNCTION_POLICY_MODE_UNSUPPORTED = "LLM_FUNCTION_POLICY_MODE_UNSUPPORTED";
  /** Una función del curso intenta usar la key personal de un docente. */
  public static final String LLM_PERSONAL_KEY_NOT_ALLOWED = "LLM_PERSONAL_KEY_NOT_ALLOWED";
  /** The organization admits only some models for practical grading; the
   * chosen one is not among them. */
  public static final String LLM_MODEL_NOT_ALLOWED_FOR_GRADING = "LLM_MODEL_NOT_ALLOWED_FOR_GRADING";
  /** El tipo del modelo (chat o embeddings) no sirve para la función. */
  public static final String LLM_DEPLOYMENT_KIND_MISMATCH = "LLM_DEPLOYMENT_KIND_MISMATCH";
  /** La función usa herramientas y el modelo no pasó la verificación de tool calling. */
  public static final String LLM_DEPLOYMENT_TOOL_CALLING_UNVERIFIED = "LLM_DEPLOYMENT_TOOL_CALLING_UNVERIFIED";
  /** El proveedor del modelo no está instalado. */
  public static final String LLM_PROVIDER_NOT_INSTALLED = "LLM_PROVIDER_NOT_INSTALLED";
  /** La función no se puede personalizar por curso. */
  public static final String LLM_FUNCTION_NOT_CUSTOMIZABLE = "LLM_FUNCTION_NOT_CUSTOMIZABLE";
  /** La cadena de candidatos tiene una cantidad inválida de modelos. */
  public static final String LLM_CHAIN_SIZE_INVALID = "LLM_CHAIN_SIZE_INVALID";
  /** La cadena de candidatos repite un modelo. */
  public static final String LLM_CHAIN_DUPLICATE = "LLM_CHAIN_DUPLICATE";
  /** Las prioridades de los respaldos no son contiguas o se repiten. */
  public static final String LLM_CHAIN_PRIORITIES_INVALID = "LLM_CHAIN_PRIORITIES_INVALID";
  /** Los candidatos del tutor deben usar proveedores distintos. */
  public static final String LLM_CHAIN_PROVIDERS_NOT_DISTINCT = "LLM_CHAIN_PROVIDERS_NOT_DISTINCT";
  /** La función no admite una cadena de candidatos. */
  public static final String LLM_CHAIN_FUNCTION_NOT_SUPPORTED = "LLM_CHAIN_FUNCTION_NOT_SUPPORTED";
  /** Los clasificadores de la moderación social repiten el mismo tipo. */
  public static final String LLM_CHAIN_CLASSIFIERS_NOT_DISTINCT = "LLM_CHAIN_CLASSIFIERS_NOT_DISTINCT";
  /** La conversación está cerrada y no admite mensajes nuevos. */
  public static final String LLM_CONVERSATION_CLOSED = "LLM_CONVERSATION_CLOSED";
  /** La versión de skill a clonar no está disponible. */
  public static final String LLM_SKILL_SOURCE_NOT_AVAILABLE = "LLM_SKILL_SOURCE_NOT_AVAILABLE";
  /** El borrador no tiene ninguna pregunta aprobada. */
  public static final String LLM_DRAFT_NO_APPROVED_QUESTIONS = "LLM_DRAFT_NO_APPROVED_QUESTIONS";
  /** Estado HTTP que los endpoints de calibración devolvían ante un dato inválido. */
  private static final int HTTP_UNPROCESSABLE = 422;
  /** Parámetro que nombra el tipo de recurso de autoría afectado. */
  private static final String RESOURCE_TYPE = "resourceType";
  /** Parámetro que nombra la dependencia que falló. */
  private static final String DEPENDENCY = "dependency";
  /** Detalle público fijo de los conflictos de calibración que viajan como token. */
  private static final String CALIBRATION_CONFLICT_DETAIL =
      "La operación de verificación de calibración no pudo completarse.";

  private CatalogCodes() {
  }

  /** Dependencia caída, sin respuesta a tiempo o con error de servidor.
   * @param detail texto para humanos
   * @param dependency nombre de la dependencia, por ejemplo {@code courses}
   * @param cause causa original, puede ser {@code null}
   * @return falla {@code SERVICE_UNAVAILABLE} */
  public static CodedException unavailable(String detail, String dependency, Throwable cause) {
    return new CodedException(
        SERVICE_UNAVAILABLE, detail, Map.of(DEPENDENCY, dependency), List.of(), cause);
  }

  /** Dependencia con una respuesta ilegible o que no autoriza al servicio.
   * @param detail texto para humanos
   * @param dependency nombre de la dependencia
   * @param cause causa original, puede ser {@code null}
   * @return falla {@code BAD_GATEWAY} */
  public static CodedException badGateway(String detail, String dependency, Throwable cause) {
    return new CodedException(
        BAD_GATEWAY, detail, Map.of(DEPENDENCY, dependency), List.of(), cause);
  }

  /** Indica si la falla del registro de idempotencia es un conflicto: la clave
   * se usó con otro contenido o el pedido original sigue en curso.
   * @param exception falla lanzada por el registro de idempotencia
   * @return {@code true} si es uno de esos dos conflictos */
  public static boolean isIdempotencyConflict(CodedException exception) {
    return LLM_IDEMPOTENCY_KEY_REUSED.equals(exception.code())
        || LLM_REQUEST_IN_PROGRESS.equals(exception.code());
  }

  /** Conflicto de calibración con detalle público fijo.
   * @param code código del catálogo del conflicto
   * @param params datos variables, sin valores nulos
   * @return falla con ese código y el detalle genérico de calibración */
  public static CodedException calibrationConflict(String code, Map<String, Object> params) {
    return new CodedException(code, CALIBRATION_CONFLICT_DETAIL, params);
  }

  /** @return detalle público fijo de los conflictos de calibración */
  public static String calibrationConflictDetail() {
    return CALIBRATION_CONFLICT_DETAIL;
  }

  /** Conflicto de estado de un recurso de autoría, con el tipo de recurso como param.
   * @param code código del catálogo del conflicto
   * @param detail texto para humanos
   * @param resourceType tipo de recurso, por ejemplo {@code rubric}
   * @return falla con ese código y {@code params.resourceType} */
  public static CodedException resourceConflict(String code, String detail, String resourceType) {
    return new CodedException(code, detail, Map.of(RESOURCE_TYPE, resourceType));
  }

  /** Falla de validación sin detalle por campo.
   * @param detail texto para humanos
   * @return falla {@code VALIDATION_ERROR} */
  public static CodedException invalid(String detail) {
    return new CodedException(VALIDATION_ERROR, detail);
  }

  /** Validación de un campo que responde 422, el estado histórico del endpoint.
   * @param detail texto para humanos
   * @param field nombre del campo inválido
   * @param fieldCode código de validación del campo
   * @param params datos variables de la regla
   * @return falla {@code VALIDATION_ERROR} con un error por campo y estado 422 */
  public static CodedException unprocessable(
      String detail, String field, String fieldCode, Map<String, Object> params) {
    return unprocessable(detail, field, fieldCode, params, null);
  }

  /** @param detail texto para humanos
   * @param field campo inválido
   * @param fieldCode código del campo
   * @param params datos variables
   * @param cause causa original, puede ser {@code null}
   * @return la misma falla de 422, con su causa */
  public static CodedException unprocessable(
      String detail, String field, String fieldCode, Map<String, Object> params, Throwable cause) {
    return new CodedException(
            VALIDATION_ERROR, detail, Map.of(), List.of(fieldError(field, fieldCode, params)), cause)
        .withHttpStatus(HTTP_UNPROCESSABLE);
  }

  /** Validación de un objeto de dominio armado con el pedido, que responde 422,
   * el estado histórico de esos rechazos.
   * @param invalid rechazo del objeto de dominio
   * @return falla {@code VALIDATION_ERROR} con su detalle y estado 422 */
  public static CodedException unprocessable(IllegalArgumentException invalid) {
    return new CodedException(VALIDATION_ERROR, invalid.getMessage(), invalid)
        .withHttpStatus(HTTP_UNPROCESSABLE);
  }

  /** Falla de validación con varios errores por campo que responde 422.
   * @param detail texto para humanos
   * @param errors errores por campo, ver {@link #fieldError}
   * @return falla {@code VALIDATION_ERROR} con esos errores y estado 422 */
  public static CodedException unprocessable(String detail, List<Map<String, Object>> errors) {
    return new CodedException(VALIDATION_ERROR, detail, Map.of(), errors)
        .withHttpStatus(HTTP_UNPROCESSABLE);
  }

  /** Error de un campo para {@link #unprocessable(String, List)}.
   * @param field nombre del campo inválido
   * @param fieldCode código de validación del campo
   * @param params datos variables de la regla
   * @return el error por campo */
  public static Map<String, Object> fieldError(
      String field, String fieldCode, Map<String, Object> params) {
    return Map.of("field", field, "code", fieldCode, "params", params);
  }

  /** Falla de validación que señala un campo y la regla que incumple.
   * @param detail texto para humanos
   * @param field nombre del campo inválido
   * @param fieldCode código de validación del campo
   * @param params datos variables de la regla (límites, valores permitidos)
   * @return falla {@code VALIDATION_ERROR} con un error por campo */
  public static CodedException invalid(
      String detail, String field, String fieldCode, Map<String, Object> params) {
    return new CodedException(
        VALIDATION_ERROR,
        detail,
        Map.of(),
        List.of(fieldError(field, fieldCode, params)));
  }
}
