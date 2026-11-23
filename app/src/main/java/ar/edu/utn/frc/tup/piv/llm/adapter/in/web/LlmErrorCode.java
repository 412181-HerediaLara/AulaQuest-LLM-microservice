package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;

/**
 * Catálogo único de códigos de error del servicio (contrato común).
 * El nombre de cada constante es el valor de cable de la extensión code.
 * Un código nunca se renombra ni se reutiliza; si deja de emitirse queda
 * deprecado. Los códigos de negocio llevan el prefijo LLM_; los que ya
 * viajaban en un campo code conservan su nombre.
 */
public enum LlmErrorCode {

  // Genéricos (sin prefijo de dominio) --------------------------------------

  /** Cuerpo o parámetros inválidos. */
  VALIDATION_ERROR(HttpStatus.BAD_REQUEST),
  /** JSON ilegible, header faltante o tipo inválido. */
  BAD_REQUEST(HttpStatus.BAD_REQUEST),
  /** Sin identidad validada. */
  UNAUTHENTICATED(HttpStatus.UNAUTHORIZED),
  /** Rol o permiso insuficiente. */
  FORBIDDEN(HttpStatus.FORBIDDEN),
  /** Recurso genérico inexistente. */
  NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Ruta inexistente. */
  ROUTE_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Método HTTP no soportado por la ruta. */
  METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED),
  /** Representación no aceptable. */
  NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE),
  /** Cuerpo demasiado grande. */
  PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE),
  /** Media type no soportado. */
  UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE),
  /** Integridad de datos sin causa conocida. */
  CONFLICT(HttpStatus.CONFLICT),
  /** Demasiados pedidos. */
  RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),
  /** Dependencia caída. */
  SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
  /** Dependencia con respuesta ilegible o inesperada. */
  BAD_GATEWAY(HttpStatus.BAD_GATEWAY),
  /** Dependencia que no responde a tiempo. */
  TIMEOUT(HttpStatus.GATEWAY_TIMEOUT),
  /** Excepción no prevista. */
  INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR),

  // Validación por campo (errors[]) -----------------------------------------

  /** Campo obligatorio ausente. */
  VALIDATION_REQUIRED(HttpStatus.BAD_REQUEST),
  /** Valor más corto que el mínimo. */
  VALIDATION_TOO_SHORT(HttpStatus.BAD_REQUEST),
  /** Valor más largo que el máximo. */
  VALIDATION_TOO_LONG(HttpStatus.BAD_REQUEST),
  /** Valor fuera de rango. */
  VALIDATION_OUT_OF_RANGE(HttpStatus.BAD_REQUEST),
  /** Formato inválido. */
  VALIDATION_INVALID_FORMAT(HttpStatus.BAD_REQUEST),
  /** Valor no permitido. */
  VALIDATION_INVALID_VALUE(HttpStatus.BAD_REQUEST),
  /** Valor duplicado. */
  VALIDATION_DUPLICATE(HttpStatus.BAD_REQUEST),

  // Generador de preguntas (borrador) ---------------------------------------

  /** Escritura sobre una versión aprobada. */
  LLM_DRAFT_NOT_EDITABLE(HttpStatus.CONFLICT),
  /** Ya hay otra versión en revisión. */
  LLM_DRAFT_VERSION_IN_REVIEW(HttpStatus.CONFLICT),
  /** Aprobación con preguntas pendientes. */
  LLM_DRAFT_PENDING_QUESTIONS(HttpStatus.CONFLICT),
  /** Aprobación con fuentes retiradas sin confirmar. */
  LLM_DRAFT_RETIRED_SOURCES(HttpStatus.CONFLICT),
  /** Borrador modificado por otro (optimistic lock). */
  LLM_DRAFT_STALE(HttpStatus.CONFLICT),
  /** Borrador de un pedido que todavía no está listo. */
  LLM_GENERATION_REQUEST_NOT_READY(HttpStatus.CONFLICT),
  /** Tope de regeneraciones alcanzado. */
  LLM_REGENERATION_LIMIT_REACHED(HttpStatus.CONFLICT),
  /** Idempotency-Key usada con otro contenido o en curso. */
  LLM_IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT),

  /** El docente debe resolver contradicciones antes de aprobar. */
  LLM_TEACHER_RULE_CONFLICT(HttpStatus.CONFLICT),
  /** El curso alcanzó su presupuesto de reglas activas. */
  LLM_TEACHER_RULE_LIMIT(HttpStatus.CONFLICT),
  /** El copiloto no pudo proponer o comparar una regla. */
  LLM_TEACHER_RULE_COPILOT_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),

  // Copiloto de autoría de desafíos prácticos -------------------------------

  /** El ChangeSet todavía se está generando. */
  LLM_AUTHORING_NOT_READY(HttpStatus.CONFLICT),
  /** El pedido de autoría venció sin ChangeSet utilizable. */
  LLM_AUTHORING_EXPIRED(HttpStatus.GONE),
  /** La generación del ChangeSet falló. */
  LLM_AUTHORING_FAILED(HttpStatus.CONFLICT),

  // Cuota y presupuesto -----------------------------------------------------

  /** Cuota diaria o tope por desafío agotado. */
  LLM_QUOTA_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS),
  /** Presupuesto de IA agotado para la función. */
  LLM_AI_BUDGET_EXHAUSTED(HttpStatus.TOO_MANY_REQUESTS),
  /** El curso no usa IA. */
  AI_DISABLED(HttpStatus.CONFLICT),
  /** El paso único de configuración de IA del curso ya no existe. */
  LLM_AI_SETUP_DEPRECATED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Cursos no conoce la cohorte o está dada de baja. */
  LLM_COURSE_COHORT_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Sin saldo de IA para el alumno. */
  LLM_AI_BALANCE_EXHAUSTED(HttpStatus.TOO_MANY_REQUESTS),
  /** Sin precio seguro para el flujo. */
  LLM_AI_PRICING_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
  /** Hay una operación económica pendiente que no admite reenvío. */
  LLM_OPERATION_UNAVAILABLE(HttpStatus.CONFLICT),
  /** La asignación supera el total del curso. */
  LLM_ALLOCATION_EXCEEDS_BUDGET(HttpStatus.CONFLICT),

  // Consumo de IA -----------------------------------------------------------

  /** Monto negativo, ilegible o con demasiados decimales. */
  LLM_INVALID_AMOUNT(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Monto menor al mínimo aceptado. */
  LLM_AMOUNT_BELOW_MINIMUM(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Dominio fuera de la lista cerrada. */
  LLM_CONSUMPTION_DOMAIN_UNKNOWN(HttpStatus.NOT_FOUND),
  /** Proveedor sin uso ni despliegue. */
  LLM_CONSUMPTION_PROVIDER_UNKNOWN(HttpStatus.NOT_FOUND),
  /** Vista de consumo por usuario deshabilitada. */
  LLM_CONSUMPTION_VIEW_DISABLED(HttpStatus.NOT_FOUND),

  // Proveedores y credenciales ----------------------------------------------

  /** El proveedor rechaza credencial, modelo o pedido. */
  LLM_PROVIDER_REJECTED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La key propia del alumno para el asistente no sirve. */
  LLM_STUDENT_KEY(HttpStatus.FAILED_DEPENDENCY),
  /** BYOK policy or limit. */
  LLM_ASSISTANT_TOKEN_CAP_REACHED(HttpStatus.CONFLICT),
  /** Classifier unavailable for the Socratic assistant. */
  LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE(HttpStatus.CONFLICT),
  /** BYOK policy or limit. */
  LLM_FUNCTION_DISABLED(HttpStatus.CONFLICT),
  /** BYOK policy or limit. */
  LLM_FUNCTION_TEACHER_KEY_ONLY(HttpStatus.CONFLICT),
  /** BYOK policy or limit. */
  LLM_FUNCTION_MODERATOR_UNAVAILABLE(HttpStatus.CONFLICT),
  /** BYOK policy or limit. */
  LLM_STUDENT_KEY_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),
  /** Las keys de alumnos están bloqueadas porque el Agente de código está en OFF. */
  STUDENT_KEYS_LOCKED_BY_CODE_AGENT(HttpStatus.CONFLICT),
  /** La organización no deja que el profesor agregue al catálogo. */
  BYOK_CATALOG_TEACHERS_OFF(HttpStatus.FORBIDDEN),

  /** Ese modelo ya existe. */
  LLM_MODEL_DEPLOYMENT_DUPLICATE(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Nombre o URL repetidos en el mismo alcance. */
  LLM_CREDENTIAL_DUPLICATED(HttpStatus.CONFLICT),
  /** Proveedor o modelo en uso. */
  LLM_CREDENTIAL_IN_USE(HttpStatus.CONFLICT),
  /** El proveedor ya tiene sus 3 modelos. */
  LLM_MODEL_LIMIT_REACHED(HttpStatus.CONFLICT),

  // RAG ---------------------------------------------------------------------

  /** Archivo de fuente inválido. */
  LLM_RAG_INVALID_SOURCE_FILE(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Ruta de pantalla de una guía de ayuda inválida. */
  LLM_HELP_ROUTE_INVALID(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Documento o fuente inexistente. */
  LLM_RAG_DOCUMENT_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Documento sin reporte de calidad. */
  LLM_RAG_QUALITY_REPORT_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** No se puede activar el documento. */
  LLM_RAG_DOCUMENT_CANNOT_BE_ACTIVATED(HttpStatus.CONFLICT),
  /** Transición de versión no permitida. */
  LLM_RAG_INVALID_VERSION_TRANSITION(HttpStatus.CONFLICT),
  /** Material bajo el umbral de calidad. */
  LLM_RAG_QUALITY_BELOW_THRESHOLD(HttpStatus.CONFLICT),
  /** Trabajo de ingesta inexistente. */
  LLM_RAG_INGESTION_JOB_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Reintento de un trabajo que no está en FAILED. */
  LLM_RAG_INGESTION_JOB_NOT_RETRYABLE(HttpStatus.CONFLICT),

  // Benchmark y golden set --------------------------------------------------

  /** Cohorte sin casos de benchmark. */
  LLM_BENCHMARK_NO_CASES(HttpStatus.BAD_REQUEST),
  /** Cohorte sin documentos activos. */
  LLM_BENCHMARK_NO_ACTIVE_DOCUMENTS(HttpStatus.BAD_REQUEST),
  /** Caso de benchmark con la misma consulta. */
  LLM_BENCHMARK_CASE_DUPLICATE(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Tamaño de golden set fuera de rango. */
  LLM_GOLDEN_SET_SIZE_INVALID(HttpStatus.CONFLICT),
  /** Golden set incompleto para calibrar. */
  LLM_GOLDEN_SET_INCOMPLETE(HttpStatus.BAD_REQUEST),
  /** Golden set con menos casos del mínimo requerido para calibrar. */
  LLM_CALIBRATION_GOLDEN_SET_TOO_SMALL(HttpStatus.BAD_REQUEST),
  /** Puntajes de referencia inválidos. */
  LLM_GOLDEN_SET_REFERENCE_SCORES_INVALID(HttpStatus.BAD_REQUEST),
  /** Alguna de las versiones pedidas no está publicada. */
  LLM_GOLDEN_SET_VERSIONS_NOT_PUBLISHED(HttpStatus.UNPROCESSABLE_ENTITY),

  // Evaluación y apelaciones ------------------------------------------------

  /** La nota ya fue apelada. */
  LLM_APPEAL_ALREADY_EXISTS(HttpStatus.CONFLICT),
  /** Venció el plazo para apelar. */
  LLM_APPEAL_WINDOW_EXPIRED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La apelación ya fue resuelta. */
  LLM_APPEAL_ALREADY_RESOLVED(HttpStatus.CONFLICT),
  /** La nota no tiene apelación para resolver. */
  LLM_APPEAL_NOT_FOUND_FOR_GRADE(HttpStatus.CONFLICT),
  /** La nota está retenida en revisión: no se puede apelar ni auditar. */
  LLM_GRADE_UNDER_REVIEW(HttpStatus.CONFLICT),
  /** La duda de la IA ya se resolvió o se liberó por vencimiento. */
  LLM_DOUBT_ALREADY_RELEASED(HttpStatus.CONFLICT),
  /** Evaluación inexistente. */
  LLM_EVALUATION_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Interacción elegible inexistente. */
  LLM_ELIGIBLE_INTERACTION_NOT_FOUND(HttpStatus.NOT_FOUND),

  // Tutor, conversaciones y agente ------------------------------------------

  /** Conversación ajena o inexistente. */
  LLM_CONVERSATION_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** La conversación no pertenece al curso. */
  LLM_CONVERSATION_COURSE_MISMATCH(HttpStatus.FORBIDDEN),
  /** Destinatario que no es alumno activo del curso. */
  LLM_STUDENT_NOT_ACTIVE(HttpStatus.FORBIDDEN),
  /** El actor no es docente / no administra el curso. */
  LLM_COURSE_NOT_TEACHER(HttpStatus.FORBIDDEN),
  /** Identidad delegada ausente o inconsistente. */
  LLM_DELEGATED_IDENTITY_INVALID(HttpStatus.FORBIDDEN),
  /** Intento de manipulación bloqueado por el guardarraíl. */
  LLM_AGENT_GUARDRAIL_BLOCKED(HttpStatus.BAD_REQUEST),
  /** Mención idempotente todavía en curso. */
  LLM_AGENT_MENTION_IN_PROGRESS(HttpStatus.CONFLICT),
  /** El chat del agente no está disponible en el curso: el docente lo apagó,
   * el curso no tiene IA o el chat está desactivado. */
  LLM_AGENT_CHAT_UNAVAILABLE(HttpStatus.CONFLICT),
  /** El alumno no eligió ninguna fuente que tenga disponible en el chat del
   * agente: el chat no arranca hasta que elija al menos una. */
  LLM_AGENT_CHAT_NO_SOURCES(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El alumno ya tiene el máximo de fuentes propias en el cuaderno. */
  LLM_NOTEBOOK_SOURCE_LIMIT_REACHED(HttpStatus.CONFLICT),
  /** La fuente no existe o es de otro alumno: se responde igual, sin distinguir. */
  LLM_NOTEBOOK_SOURCE_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** La fuente no está fallida, o su fallo no se resuelve reintentando. */
  LLM_NOTEBOOK_SOURCE_NOT_RETRYABLE(HttpStatus.CONFLICT),
  /** El archivo o la dirección no se pueden usar como fuente. */
  LLM_NOTEBOOK_UNSUPPORTED_SOURCE(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El archivo pesa más que el máximo del cuaderno. */
  LLM_NOTEBOOK_FILE_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE),
  /** El alumno ya tiene el máximo de archivos propios que fijó el curso. */
  LLM_NOTEBOOK_FILE_LIMIT_REACHED(HttpStatus.CONFLICT),
  /** El alumno usó todas las interacciones del período: trae cuándo se restablecen. */
  LLM_NOTEBOOK_INTERACTION_LIMIT_REACHED(HttpStatus.TOO_MANY_REQUESTS),
  /** La key del alumno falló al responder en el cuaderno: no cae a otra key. */
  LLM_STUDENT_KEY_FAILED(HttpStatus.FAILED_DEPENDENCY),
  /** La misma pregunta del cuaderno ya se está respondiendo: no se corre dos veces. */
  LLM_NOTEBOOK_TURN_IN_PROGRESS(HttpStatus.CONFLICT),
  /** La pregunta se canceló: reintentar con la misma clave no la procesa. */
  LLM_NOTEBOOK_TURN_CANCELLED(HttpStatus.CONFLICT),
  /** La pregunta ya terminó, así que no se puede cancelar. */
  LLM_NOTEBOOK_TURN_ALREADY_COMPLETED(HttpStatus.CONFLICT),
  /** El docente o la organización apagaron el resumen en PDF. */
  LLM_NOTEBOOK_PDF_DISABLED(HttpStatus.CONFLICT),
  /** Ya hay un PDF en preparación para el alumno en el curso. */
  LLM_NOTEBOOK_PDF_IN_PROGRESS(HttpStatus.CONFLICT),
  /** El PDF todavía no está listo para descargar. */
  LLM_NOTEBOOK_PDF_NOT_READY(HttpStatus.CONFLICT),
  /** El resumen no tiene plan o no hay fuentes elegidas. */
  LLM_NOTEBOOK_PLAN_EMPTY(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El plan cambió desde que el alumno lo leyó. */
  LLM_NOTEBOOK_PLAN_VERSION_CONFLICT(HttpStatus.CONFLICT),
  /** Solo se retoca el plan del último resumen de la conversación. */
  LLM_NOTEBOOK_PLAN_NOT_LATEST(HttpStatus.CONFLICT),

  // Skills ------------------------------------------------------------------

  /** Skill de evaluador desconocida. */
  UNKNOWN_SKILL_KEY(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La skill origen de la clonación no existe. */
  LLM_SKILL_ORIGIN_NOT_FOUND(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La skill origen de la clonación no es pública. */
  LLM_SKILL_SOURCE_NOT_PUBLIC(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La clave destino de la clonación ya está en uso. */
  LLM_SKILL_TARGET_ALREADY_EXISTS(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Una skill o el conjunto adjunto supera el tope de contexto del prompt. */
  LLM_SKILL_CONTEXT_LIMIT(HttpStatus.UNPROCESSABLE_ENTITY),

  // Credenciales y modelos candidatos ---------------------------------------

  /** La credencial del proveedor no está activa. */
  LLM_CREDENTIAL_NOT_ACTIVE(HttpStatus.CONFLICT),
  /** El modelo candidato no existe o está deshabilitado. */
  LLM_CANDIDATE_NOT_FOUND(HttpStatus.CONFLICT),
  /** El candidato no cumple los requisitos para activarse. */
  LLM_CANDIDATE_NOT_ACTIVATABLE(HttpStatus.CONFLICT),
  /** El modelo no está habilitado en este servidor. */
  LLM_MODEL_NOT_ENABLED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La función no tiene modelo asignado. Es un estado de configuración, no
   * una falla de persistencia. */
  LLM_MODEL_NOT_ASSIGNED(HttpStatus.SERVICE_UNAVAILABLE),

  // Idempotencia -------------------------------------------------------------

  /** El pedido original con esa clave de idempotencia sigue en curso. */
  LLM_REQUEST_IN_PROGRESS(HttpStatus.CONFLICT),

  // Moderación --------------------------------------------------------------

  /** Categoría desconocida del corpus. */
  LLM_MODERATION_UNKNOWN_CATEGORY(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Severidad que contradice al corpus. */
  LLM_MODERATION_BLOCK_SEVERITY_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Categoría protegida con severidad baja. */
  LLM_MODERATION_PROTECTED_CATEGORY_LOW(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Severidad y categoría incoherentes. */
  LLM_MODERATION_SEVERITY_CATEGORY_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El golden no admite edición directa. */
  LLM_MODERATION_GOLDEN_READ_ONLY(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Solapamiento con el golden. */
  LLM_MODERATION_OVERLAPS_GOLDEN(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Solapamiento con el set de calibración. */
  LLM_MODERATION_OVERLAPS_CALIBRATION(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La operación dejaría una categoría vacía. */
  LLM_MODERATION_CATEGORY_WOULD_BE_EMPTY(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Veredicto no unánime. */
  LLM_MODERATION_POLICY_NOT_UNANIMOUS(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Proveedor no habilitado para la política. */
  LLM_MODERATION_PROVIDER_NOT_ENABLED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** No hay llamadas por completar. */
  LLM_MODERATION_NOTHING_TO_COMPLETE(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Cambió la cantidad de llamadas faltantes confirmada. */
  LLM_MODERATION_MISSING_CALLS_CHANGED(HttpStatus.CONFLICT),
  /** Ya hay una completación en curso. */
  LLM_MODERATION_COMPLETION_IN_PROGRESS(HttpStatus.CONFLICT),
  /** Faltan respuestas guardadas para calibrar. */
  LLM_MODERATION_RESPONSES_MISSING(HttpStatus.CONFLICT),
  /** La versión no tiene examen guardado. */
  LLM_MODERATION_EXAM_MISSING(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El examen no alcanza el umbral requerido. */
  LLM_MODERATION_EXAM_NOT_MET(HttpStatus.UNPROCESSABLE_ENTITY),
  /** No existe la versión de política. */
  LLM_MODERATION_POLICY_VERSION_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** No existe la versión del golden. */
  LLM_MODERATION_GOLDEN_VERSION_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** La política vigente cambió. */
  LLM_MODERATION_ACTIVE_VERSION_CHANGED(HttpStatus.CONFLICT),
  /** Esa versión ya rige. */
  LLM_MODERATION_ALREADY_ACTIVE(HttpStatus.CONFLICT),
  /** El mapa nombra una categoría desconocida. */
  LLM_MODERATION_CATEGORY_MAP_UNKNOWN_CATEGORY(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Una categoría no violación debe ser BAJA. */
  LLM_MODERATION_NONE_MUST_BE_LOW(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El mapa del proveedor contradice al corpus. */
  LLM_MODERATION_PROVIDER_CATEGORY_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Categorías mapeadas sin severidad unánime. */
  LLM_MODERATION_PROVIDER_CATEGORY_NOT_UNANIMOUS(HttpStatus.UNPROCESSABLE_ENTITY),

  // Medallas de tutor -------------------------------------------------------

  /** El tutor interceptó la consulta por política. */
  LLM_TUTOR_BLOCKED(HttpStatus.OK),
  /** Respuesta servida desde caché. */
  LLM_TUTOR_CACHED(HttpStatus.OK),
  /** El tutor no está disponible. */
  LLM_TUTOR_UNAVAILABLE(HttpStatus.OK),
  /** Material insuficiente para responder. */
  LLM_TUTOR_INSUFFICIENT_MATERIAL(HttpStatus.OK),

  // Códigos preservados con su nombre histórico -----------------------------

  /** Posible bucle en el hilo; consumido por chat-service. */
  LOOP_SUSPECTED(HttpStatus.TOO_MANY_REQUESTS),
  /** Recurso de calibración no disponible (oculta existencia). */
  CALIBRATION_RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Operación de calibración no permitida. */
  CALIBRATION_OPERATION_NOT_ALLOWED(HttpStatus.FORBIDDEN),
  /** Golden set derivado incompleto. */
  CALIBRATION_GOLDEN_SET_INCOMPLETE(HttpStatus.BAD_REQUEST),
  /** Presupuesto de calibración excedido. */
  CALIBRATION_BUDGET_EXCEEDED(HttpStatus.PAYLOAD_TOO_LARGE),
  /** Activación concurrente de calibración perdida. */
  CALIBRATION_ACTIVATION_CONFLICT(HttpStatus.CONFLICT),
  /** La corrida indicada ya no es la calibración activa. */
  CALIBRATION_ACTIVATION_NOT_ACTIVE(HttpStatus.CONFLICT),
  /** Política de calibración no configurada. */
  CALIBRATION_POLICY_NOT_CONFIGURED(HttpStatus.CONFLICT),
  /** El borrador ya tiene una corrida con otro modelo. */
  CALIBRATION_DRAFT_RUN_MODEL_MISMATCH(HttpStatus.CONFLICT),
  /** La revisión del borrador de calibración cambió. */
  CALIBRATION_DRAFT_REVISION_CONFLICT(HttpStatus.CONFLICT),
  /** No hay un usuario delegado que firme la operación. */
  CALIBRATION_CALLER_NOT_FOUND(HttpStatus.CONFLICT),
  /** La rúbrica o el golden set elegidos no están publicados en el curso. */
  CALIBRATION_RESOURCE_NOT_ELIGIBLE(HttpStatus.CONFLICT),
  /** Faltan la rúbrica o el golden set institucionales publicados. */
  LLM_INSTITUTIONAL_RESOURCES_NOT_PUBLISHED(HttpStatus.CONFLICT),
  /** No hay perfil de calibración institucional configurado. */
  LLM_INSTITUTIONAL_PROFILE_NOT_CONFIGURED(HttpStatus.CONFLICT),
  /** No hay un modelo candidato seleccionado para calibrar. */
  LLM_CALIBRATION_TARGET_NOT_SELECTED(HttpStatus.CONFLICT),
  /** La corrida de calibración no existe. */
  CALIBRATION_RUN_NOT_FOUND(HttpStatus.CONFLICT),
  /** La corrida no tiene rúbrica o golden set. */
  CALIBRATION_RUN_TARGETS_MISSING(HttpStatus.CONFLICT),
  /** Faltan rúbrica o golden set en el borrador de calibración. */
  LLM_CALIBRATION_DRAFT_INCOMPLETE(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El borrador de calibración ya no se puede editar. */
  LLM_CALIBRATION_DRAFT_NOT_EDITABLE(HttpStatus.CONFLICT),
  /** El texto o el motivo de la guía base del evaluador no es válido. */
  LLM_BASE_GUIDE_INVALID(HttpStatus.BAD_REQUEST),
  /** La versión de la guía base del evaluador no existe. */
  LLM_BASE_GUIDE_VERSION_NOT_FOUND(HttpStatus.NOT_FOUND),
  /**
   * Otra persona guardó la guía base del evaluador después de la versión que se
   * leyó.
   */
  LLM_BASE_GUIDE_VERSION_CONFLICT(HttpStatus.CONFLICT),
  /** El cambio de la guía base toca el piso y falta la confirmación explícita. */
  LLM_BASE_GUIDE_FLOOR_CONFIRMATION_REQUIRED(HttpStatus.CONFLICT),
  /** El curso no tiene una calibración activa para comparar. */
  LLM_SHADOW_NO_ACTIVE_CALIBRATION(HttpStatus.CONFLICT),
  /** La rúbrica candidata es la activa del curso. */
  LLM_SHADOW_CANDIDATE_IS_ACTIVE(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El recurso ya no es un borrador. */
  LLM_RESOURCE_NOT_DRAFT(HttpStatus.CONFLICT),
  /** Solo una versión publicada puede originar una nueva versión. */
  LLM_VERSION_SOURCE_NOT_PUBLISHED(HttpStatus.CONFLICT),
  /** Ya hay una rúbrica activa del curso con ese nombre. */
  LLM_RUBRIC_NAME_TAKEN(HttpStatus.CONFLICT),
  /** Los criterios son iguales a los de otra rúbrica del curso. */
  LLM_RUBRIC_DUPLICATE_CONTENT(HttpStatus.CONFLICT),
  /** La versión nueva repite criterios, niveles y casos de su base. */
  LLM_RUBRIC_VERSION_UNCHANGED(HttpStatus.CONFLICT),
  /** Se agotó el presupuesto mensual de IA de la plataforma. */
  LLM_PLATFORM_BUDGET_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS),
  /** La versión institucional sobre la que se decide ya no es la vigente. */
  LLM_INSTITUTIONAL_OFFER_STALE(HttpStatus.CONFLICT),
  /** Ya hay un golden set del curso con ese nombre. */
  LLM_GOLDEN_SET_NAME_TAKEN(HttpStatus.CONFLICT),
  /** El recurso cambió mientras se publicaba. */
  LLM_RESOURCE_MODIFIED_DURING_PUBLISH(HttpStatus.CONFLICT),
  /** El recurso tiene usos vinculados y no se puede retirar. */
  LLM_RESOURCE_IN_USE(HttpStatus.CONFLICT),
  /** Las dimensiones de la rúbrica son inválidas. */
  LLM_RUBRIC_DIMENSIONS_INVALID(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Los pesos de las dimensiones son inválidos. */
  LLM_RUBRIC_WEIGHTS_INVALID(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Las anclas de una dimensión son inválidas. */
  LLM_RUBRIC_ANCHORS_INVALID(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La plantilla institucional publicada no existe. */
  LLM_RUBRIC_TEMPLATE_NOT_FOUND(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El golden set elegido no está publicado en el curso. */
  LLM_GOLDEN_SET_NOT_PUBLISHED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El golden set no tiene referencias humanas completas. */
  LLM_GOLDEN_SET_REFERENCES_INCOMPLETE(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El bundle de rúbrica asistida no cumple las reglas. */
  RUBRIC_BUNDLE_INVALID(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El bundle de rúbrica usa una versión de esquema no admitida. */
  RUBRIC_BUNDLE_SCHEMA_UNSUPPORTED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Validaciones previas insuficientes seguidas: el asistente queda bloqueado. */
  EVALUATION_AUTHORING_BLOCKED(HttpStatus.TOO_MANY_REQUESTS),
  /** Ya hay un trabajo del asistente en curso para el usuario y el curso. */
  AUTHORING_JOB_ACTIVE(HttpStatus.CONFLICT),
  /** La propuesta exige una validación previa suficiente y vigente. */
  AUTHORING_PREFLIGHT_REQUIRED(HttpStatus.CONFLICT),
  /** No hay modelo o capacidades para calibrar lo que se confirma. */
  AUTHORING_CALIBRATION_UNAVAILABLE(HttpStatus.CONFLICT),
  /** La rúbrica base del curso no existe. */
  LLM_BASELINE_RUBRIC_NOT_FOUND(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La rúbrica base del curso no está publicada. */
  LLM_BASELINE_RUBRIC_NOT_PUBLISHED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El overlay no tiene dimensiones propias para publicarse. */
  LLM_OVERLAY_NO_CUSTOM_DIMENSIONS(HttpStatus.CONFLICT),
  /** La versión base del golden set no existe o no está publicada. */
  LLM_GOLDEN_SET_BASE_NOT_PUBLISHED(HttpStatus.CONFLICT),
  /** El curso ya posee un golden set. */
  LLM_GOLDEN_SET_ALREADY_EXISTS(HttpStatus.CONFLICT),
  /** La rúbrica origen del preset no es una rúbrica modular publicada del curso. */
  LLM_PRESET_SOURCE_RUBRIC_INVALID(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La rúbrica y el golden set no pertenecen al mismo curso. */
  LLM_RESOURCES_COURSE_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La fila del lote de importación no puede modificarse. */
  LLM_IMPORT_ROW_NOT_EDITABLE(HttpStatus.CONFLICT),
  /** El lote de importación no puede validarse en su estado. */
  LLM_IMPORT_BATCH_NOT_VALIDATABLE(HttpStatus.CONFLICT),
  /** El lote de importación no está listo para confirmarse. */
  LLM_IMPORT_BATCH_NOT_READY(HttpStatus.CONFLICT),
  /** El modelo (deployment) elegido no existe. */
  LLM_DEPLOYMENT_NOT_FOUND(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El modelo (deployment) elegido no está habilitado o su key no está activa. */
  LLM_DEPLOYMENT_DISABLED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El modelo elegido es de otro curso, de otro docente o de la key de un curso. */
  LLM_DEPLOYMENT_FOREIGN_SCOPE(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La función está apagada en la organización, ni siquiera con key personal. */
  LLM_FUNCTION_OFF(HttpStatus.CONFLICT),
  /** La función exige la key de un docente y el curso no tiene una activa. */
  LLM_FUNCTION_REQUIRES_TEACHER_KEY(HttpStatus.CONFLICT),
  /** La key del docente no está disponible y no hay respaldo. */
  LLM_TEACHER_KEY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
  /** El alumno llegó al tope de la key del docente y no hay respaldo. */
  LLM_TEACHER_KEY_STUDENT_CAP_REACHED(HttpStatus.TOO_MANY_REQUESTS),
  /** El curso agotó el tope de respaldo a la key de la organización. */
  LLM_FALLBACK_CAP_REACHED(HttpStatus.TOO_MANY_REQUESTS),
  /** Una función de la que depende esta no está disponible. */
  LLM_FUNCTION_DEPENDENCY_UNAVAILABLE(HttpStatus.CONFLICT),
  /** Falta aceptar los términos de uso de datos para activar la key. */
  LLM_PERSONAL_KEY_TERMS_REQUIRED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Reemplazar la key activa de otro docente exige confirmarlo. */
  LLM_PERSONAL_KEY_REPLACE_CONFIRMATION_REQUIRED(HttpStatus.CONFLICT),
  /** Quien pide no puede desactivar esta activación de key personal. */
  LLM_PERSONAL_KEY_DEACTIVATION_FORBIDDEN(HttpStatus.FORBIDDEN),
  /** La política de la función es inválida. */
  LLM_FUNCTION_POLICY_INVALID(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Faltó confirmar las funciones que dependen de esta. */
  LLM_FUNCTION_POLICY_DEPENDENTS_UNACKNOWLEDGED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La organización no tiene un modelo habilitado para activar el respaldo. */
  LLM_FUNCTION_POLICY_FALLBACK_WITHOUT_MODEL(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La función no admite el modo pedido. */
  LLM_FUNCTION_POLICY_MODE_UNSUPPORTED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** The organization admits only some models for practical grading; the
   * chosen one is not among them. */
  LLM_MODEL_NOT_ALLOWED_FOR_GRADING(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El tipo del modelo (chat o embeddings) no sirve para la función. */
  LLM_DEPLOYMENT_KIND_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La función usa herramientas y el modelo no pasó la verificación de tool calling. */
  LLM_DEPLOYMENT_TOOL_CALLING_UNVERIFIED(HttpStatus.CONFLICT),
  /** Una función del curso intenta usar la key personal de un docente. */
  LLM_PERSONAL_KEY_NOT_ALLOWED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** El proveedor del modelo no está instalado. */
  LLM_PROVIDER_NOT_INSTALLED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La función no se puede personalizar por curso. */
  LLM_FUNCTION_NOT_CUSTOMIZABLE(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La cadena de candidatos tiene una cantidad inválida de modelos. */
  LLM_CHAIN_SIZE_INVALID(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La cadena de candidatos repite un modelo. */
  LLM_CHAIN_DUPLICATE(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Las prioridades de los respaldos no son contiguas o se repiten. */
  LLM_CHAIN_PRIORITIES_INVALID(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Los candidatos del tutor deben usar proveedores distintos. */
  LLM_CHAIN_PROVIDERS_NOT_DISTINCT(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La función no admite una cadena de candidatos. */
  LLM_CHAIN_FUNCTION_NOT_SUPPORTED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Los clasificadores de la moderación social repiten el mismo tipo. */
  LLM_CHAIN_CLASSIFIERS_NOT_DISTINCT(HttpStatus.UNPROCESSABLE_ENTITY),
  /** La conversación está cerrada y no admite mensajes nuevos. */
  LLM_CONVERSATION_CLOSED(HttpStatus.CONFLICT),
  /** La versión de skill a clonar no está disponible. */
  LLM_SKILL_SOURCE_NOT_AVAILABLE(HttpStatus.CONFLICT),
  /** El borrador no tiene ninguna pregunta aprobada. */
  LLM_DRAFT_NO_APPROVED_QUESTIONS(HttpStatus.CONFLICT),
  /** Una dependencia de calibración no responde. */
  CALIBRATION_DEPENDENCY_FAILURE(HttpStatus.SERVICE_UNAVAILABLE),
  /** Falta el motivo de una verificación manual. */
  MANUAL_VERIFICATION_REASON_REQUIRED(HttpStatus.BAD_REQUEST),
  /** Verificación inexistente. */
  VERIFICATION_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** La ventana de verificación ya está abierta. */
  VERIFICATION_ALREADY_OPEN(HttpStatus.CONFLICT),
  /** Corrida histórica no reactivable. */
  HISTORICAL_CALIBRATION_NOT_REACTIVATABLE(HttpStatus.CONFLICT),
  /** Sin deployment elegible calibrado. */
  CALIBRATED_PROVIDER_UNAVAILABLE(HttpStatus.CONFLICT),
  /** Verificación de calibración pendiente. */
  CALIBRATION_VERIFICATION_PENDING(HttpStatus.CONFLICT),
  /** Precondición de reactivación no cumplida. */
  REACTIVATION_PRECONDITION_FAILED(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Deployment evaluador indisponible. */
  EVALUATOR_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
  /** Fallo operativo de verificación. */
  VERIFICATION_OPERATIONAL_FAILURE(HttpStatus.SERVICE_UNAVAILABLE),
  /** Fallback prohibido para evaluador. */
  EVALUATOR_FALLBACK_FORBIDDEN(HttpStatus.CONFLICT),
  /** Contenido de skill rechazado. */
  SKILL_CONTENT_REJECTED(HttpStatus.BAD_REQUEST),
  /** Contenido de skill demasiado grande. */
  SKILL_CONTENT_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE),
  /** Pedido de skill inválido. */
  SKILL_REQUEST_INVALID(HttpStatus.BAD_REQUEST),
  /** Conflicto de versión de skill. */
  SKILL_VERSION_CONFLICT(HttpStatus.CONFLICT),
  /** Transición de estado de skill inválida. */
  SKILL_INVALID_TRANSITION(HttpStatus.CONFLICT),
  /** Validación semántica de skill fallida. */
  SKILL_SEMANTIC_VALIDATION(HttpStatus.UNPROCESSABLE_ENTITY),
  /** Actor sin permiso sobre la skill. */
  SKILL_FORBIDDEN(HttpStatus.FORBIDDEN),
  /** Una dependencia de skills (Courses/Gateway) no responde. */
  SKILL_DEPENDENCY_FAILURE(HttpStatus.SERVICE_UNAVAILABLE),
  /** Snapshot de required-resource inconsistente. */
  REQUIRED_RESOURCE_VERSION_CONFLICT(HttpStatus.CONFLICT),
  /** Snapshot inconsistente sin causa específica. */
  SYNC_BATCH_INVALID(HttpStatus.BAD_REQUEST),
  /** Estado de calibración no disponible. */
  CALIBRATION_STATUS_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
  /** Header de correlación obligatorio ausente. */
  REQUIRED_CORRELATION_HEADER_MISSING(HttpStatus.BAD_REQUEST),
  /** Incidente de skill inexistente. */
  INCIDENT_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Versión de skill inexistente. */
  SKILL_VERSION_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Intento inexistente. */
  ATTEMPT_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Pedido de reproceso inválido. */
  REPROCESS_REQUEST_INVALID(HttpStatus.BAD_REQUEST),
  /** Incidente no reprocesable. */
  INCIDENT_NOT_REPROCESSABLE(HttpStatus.CONFLICT),
  /** Versión de skill no invocable. */
  SKILL_VERSION_NOT_INVOCABLE(HttpStatus.CONFLICT),
  /** Ya hay un reproceso abierto. */
  REPROCESSING_ALREADY_OPEN(HttpStatus.CONFLICT),

  // Copiloto de calibración (contrato v1).
  // Los códigos de fallo del turno no son HTTP y no van aquí.

  /** Cuerpo, cabeceras o texto inválidos del copiloto. */
  COPILOT_VALIDATION(HttpStatus.BAD_REQUEST),
  /** El curso no tiene IA habilitada para el copiloto. */
  COPILOT_AI_DISABLED(HttpStatus.FORBIDDEN),
  /** Sesión inexistente o ajena. */
  COPILOT_SESSION_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Turno inexistente o ajeno. */
  COPILOT_TURN_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** La revisión que mandó el docente ya no es la vigente. */
  COPILOT_REVISION_CONFLICT(HttpStatus.CONFLICT),
  /** Ya hay un turno en curso en la sesión. */
  COPILOT_TURN_IN_PROGRESS(HttpStatus.CONFLICT),
  /** Se pidió avanzar sin completar la etapa. */
  COPILOT_STAGE_INCOMPLETE(HttpStatus.CONFLICT),
  /** La propuesta no existe o ya fue resuelta. */
  COPILOT_PROPOSAL_NOT_PENDING(HttpStatus.CONFLICT),
  /** La sesión venció por inactividad. */
  COPILOT_SESSION_EXPIRED(HttpStatus.GONE),
  /** La sesión agotó sus mensajes con modelo. */
  COPILOT_TURN_LIMIT_REACHED(HttpStatus.TOO_MANY_REQUESTS),
  /** Sin saldo o presupuesto del AI Gateway. */
  COPILOT_QUOTA_EXCEEDED(HttpStatus.PAYMENT_REQUIRED);

  /** Nombre del parámetro de cable que lleva el identificador. */
  public static final String PROPERTY = "code";
  /** Prefijo de los códigos de moderación. */
  private static final String MODERATION_PREFIX = "LLM_MODERATION_";
  /** Regla de política que comparte el código de idempotencia general. */
  private static final String RULE_IDEMPOTENCY_KEY_REUSED = "idempotency_key_reused";
  /** Regla de política que es un error de validación. */
  private static final String RULE_ACTOR_REQUIRED = "actor_required";
  /** Regla de política que es un error de validación. */
  private static final String RULE_REASON_REQUIRED = "reason_required";

  /** Estado HTTP canónico del código (documental: el handler fija el real). */
  private final HttpStatus httpStatus;

  LlmErrorCode(HttpStatus statusParam) {
    this.httpStatus = statusParam;
  }

  /** @return el valor de cable del código, igual al nombre de la constante */
  public String code() {
    return name();
  }

  /** @return el estado HTTP canónico del código */
  public HttpStatus status() {
    return httpStatus;
  }

  /** @param code valor de cable a buscar
   * @return el código del catálogo, vacío si no pertenece a este servicio */
  public static Optional<LlmErrorCode> from(String code) {
    if (code == null) {
      return Optional.empty();
    }
    return Arrays.stream(values()).filter(value -> value.name().equals(code)).findFirst();
  }

  /** @param detail texto para humanos
   * @return una falla codificada con este código */
  public CodedException exception(String detail) {
    return new CodedException(name(), detail);
  }

  /** @param detail texto para humanos
   * @param params datos variables del mensaje
   * @return una falla codificada con este código */
  public CodedException exception(String detail, Map<String, Object> params) {
    return new CodedException(name(), detail, params);
  }

  /** @param detail texto para humanos
   * @param cause causa original
   * @return una falla codificada con este código */
  public CodedException exception(String detail, Throwable cause) {
    return new CodedException(name(), detail, cause);
  }

  /** @param detail texto para humanos
   * @param params datos variables del mensaje
   * @param errors errores de validación por campo
   * @return una falla codificada con este código */
  public CodedException exception(
      String detail, Map<String, Object> params, List<Map<String, Object>> errors) {
    return new CodedException(name(), detail, params, errors);
  }

  /** Falla con un estado HTTP distinto del canónico, para conservar el histórico.
   * @param status estado HTTP a responder
   * @param detail texto para humanos
   * @return una falla codificada con este código y ese estado */
  public CodedException exceptionWithStatus(HttpStatus status, String detail) {
    return CodedException.withStatus(status.value(), name(), detail);
  }

  /** @param exception falla codificada
   * @return su estado HTTP explícito si lo tiene, si no el del catálogo;
   *     500 si el código no pertenece al catálogo */
  public static HttpStatus statusOf(CodedException exception) {
    if (exception.httpStatus() != null) {
      return HttpStatus.valueOf(exception.httpStatus());
    }
    return from(exception.code())
        .map(LlmErrorCode::status)
        .orElse(HttpStatus.INTERNAL_SERVER_ERROR);
  }

  /** @param ruleCode regla en minúsculas (por ejemplo {@code exam_missing})
   * @return el código del catálogo correspondiente a la regla */
  public static LlmErrorCode moderation(String ruleCode) {
    if (RULE_IDEMPOTENCY_KEY_REUSED.equals(ruleCode)) {
      return LLM_IDEMPOTENCY_KEY_REUSED;
    }
    if (RULE_ACTOR_REQUIRED.equals(ruleCode) || RULE_REASON_REQUIRED.equals(ruleCode)) {
      return VALIDATION_ERROR;
    }
    return valueOf(MODERATION_PREFIX + ruleCode.toUpperCase(Locale.ROOT));
  }
}
