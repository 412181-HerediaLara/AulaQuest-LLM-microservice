package ar.edu.utn.frc.tup.piv.llm.application.inference;

import ar.edu.utn.frc.tup.piv.llm.application.exception.IdempotencyKeyReusedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.OutputSchemaSupport;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;

/**
 * Acepta un pedido de inferencia y lo guarda antes de despachar. Repetirlo con
 * el mismo cuerpo devuelve la operación tal como está; con otro cuerpo, se
 * rechaza. Flag apagada, curso sin IA, Cursos caído o sin presupuesto: se
 * rechaza sin guardar nada, y se puede reintentar con el mismo id.
 */
// Con la política reteniendo la función (OFF, o TEACHER_KEY_ONLY sin key
// usable) acepta en WAITING con el motivo y ai_hold_until, sin reservar. Con
// la key del docente sirviendo tampoco reserva el presupuesto de la organización.
public class AcceptInference {
  /** Operaciones guardadas. */
  private final InferenceOperationRepository operations;
  /** Modo de IA del curso (interruptor maestro). */
  private final CourseAiModePort modes;
  /** Bolsa de presupuesto. */
  private final InferenceBudgetPort budget;
  /** Lector del esquema pedido. */
  private final ObjectMapper mapper;
  /** Modelo, para saber si el curso tiene uno habilitado. */
  private final InferenceModelPort model;
  /** Reloj, para fijar hasta cuándo retiene la política. */
  private final Clock clock;

  /** @param operationsParam operaciones guardadas
   * @param modesParam modo de IA del curso
   * @param budgetParam bolsa de presupuesto
   * @param mapperParam lector JSON
   * @param modelParam modelo del evaluador de prácticos */
  public AcceptInference(InferenceOperationRepository operationsParam, CourseAiModePort modesParam,
      InferenceBudgetPort budgetParam, ObjectMapper mapperParam, InferenceModelPort modelParam) {
    this(operationsParam, modesParam, budgetParam, mapperParam, modelParam, Clock.systemUTC());
  }

  /** @param operationsParam operaciones guardadas
   * @param modesParam modo de IA del curso
   * @param budgetParam bolsa de presupuesto
   * @param mapperParam lector JSON
   * @param modelParam modelo del evaluador de prácticos
   * @param clockParam reloj de la retención */
  public AcceptInference(InferenceOperationRepository operationsParam, CourseAiModePort modesParam,
      InferenceBudgetPort budgetParam, ObjectMapper mapperParam, InferenceModelPort modelParam, Clock clockParam) {
    this.clock = clockParam;
    this.model = modelParam;
    this.operations = operationsParam;
    this.modes = modesParam;
    this.budget = budgetParam;
    this.mapper = mapperParam;
  }

  /** @param command pedido
   * @return la operación y si es nueva (202) o una repetición (200) */
  public Accepted accept(Command command) {
    if (!Boolean.TRUE.equals(command.evaluatorEnabled())) {
      throw new InferenceRejectedException(InferenceRejectedException.Reason.EVALUATOR_DISABLED);
    }
    var existing = operations.find(command.key());
    if (existing.isPresent()) {
      return repeated(existing.get(), command);
    }
    requireSupportedSchema(command.payload().outputSchema());
    CourseAiMode mode = modes.modeOf(command.key().courseCohortId());
    if (mode == CourseAiMode.NO_AI) {
      throw new CourseAiDisabledException(command.key().courseCohortId(), AiCallDomain.UNATTRIBUTED);
    }
    if (mode != CourseAiMode.AI_ENABLED) {
      throw new InferenceRejectedException(InferenceRejectedException.Reason.COURSE_MODE_UNAVAILABLE);
    }
    var route = model.route(command.key().courseCohortId());
    if (!route.personal() && !route.held()) {
      reserveFromOrganization(command);
    }
    var accepted = InferenceOperation.accepted(command.key(), command.requestHash(), command.payload());
    if (route.held()) {
      accepted = accepted.waiting(route.reason(), clock.instant().plus(route.holdFor()));
    }
    if (!operations.insert(accepted)) {
      return repeated(operations.find(command.key()).orElseThrow(), command);
    }
    return new Accepted(accepted, true);
  }

  private void reserveFromOrganization(Command command) {
    if (!model.available(command.key().courseCohortId())) {
      throw new InferenceRejectedException(InferenceRejectedException.Reason.MODEL_UNAVAILABLE);
    }
    if (!budget.reserve(command.key(), command.payload().estimatedUsd())) {
      throw new InferenceRejectedException(InferenceRejectedException.Reason.BUDGET_EXHAUSTED);
    }
  }

  private static Accepted repeated(InferenceOperation existing, Command command) {
    if (!existing.requestHash().equals(command.requestHash())) {
      throw new IdempotencyKeyReusedException();
    }
    return new Accepted(existing, false);
  }

  private void requireSupportedSchema(String schema) {
    try {
      OutputSchemaSupport.requireSupported(mapper.readTree(schema));
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("output schema is not valid JSON", e);
    }
  }

  /** @param key identidad idempotente
   * @param requestHash hash del cuerpo
   * @param evaluatorEnabled flag del llamador; ausente cuenta como apagada
   * @param payload pedido */
  public record Command(InferenceKey key, String requestHash, Boolean evaluatorEnabled,
      InferenceOperation.Payload payload) { }

  /** @param operation operación guardada
   * @param created si se creó ahora */
  public record Accepted(InferenceOperation operation, boolean created) { }
}
