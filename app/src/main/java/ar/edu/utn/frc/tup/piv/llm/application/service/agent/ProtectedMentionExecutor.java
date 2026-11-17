package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort.Protection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyRouting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.MultidomainBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.MultidomainBudgetSettings.Flow;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Claim funcional con fencing; la autorización monetaria sigue en el ledger. */
@Component
public final class ProtectedMentionExecutor {
  /** Detalle cuando el rol declarado no coincide con la membresía. */
  private static final String ROLE_MISMATCH = "El rol no coincide con la membresía de la cohorte";
  /** Registro funcional existente. */
  private final AgentMentionLogPort log;
  /** Admisión monetaria existente. */
  private final MultidomainBudgetGate gate;
  /** Autoridad externa de inscripción. */
  private final CourseMembershipPort memberships;
  /** Respuestas funcionales existentes. */
  private final MentionReplay replay;
  /** Propietario del procesamiento síncrono, nunca heredado por workers. */
  private final ThreadLocal<Protection> owner = new ThreadLocal<>();
  /** Key personal que un docente activó para el @agente del curso, o {@code null}. */
  private PersonalKeyRouting personalKeys;

  /** @param logParam registro
   * @param gateParam admisión
   * @param membershipsParam Courses
   * @param quotas cuotas operativas, no monetarias */
  public ProtectedMentionExecutor(AgentMentionLogPort logParam, MultidomainBudgetGate gateParam,
      CourseMembershipPort membershipsParam, QuotaRegistry quotas) {
    log = logParam;
    gate = gateParam;
    memberships = membershipsParam;
    replay = new MentionReplay(quotas, Clock.systemUTC());
  }

  /** @param request mención
   * @return únicamente alumnos y cohortes explícitamente habilitados */
  public boolean enabled(AgentMentionService.Request request) {
    return "student".equalsIgnoreCase(request.senderRole()) && controls(request);
  }

  /** @param request mención, también si declara docente
   * @return si exige identidad antes de excluir el saldo individual */
  public boolean controls(AgentMentionService.Request request) {
    return gate.enforces(Flow.AGENT_MENTION, request.cohortUuid());
  }

  /** @param personalKeysParam activaciones de la key personal por curso */
  @Autowired(required = false)
  void setPersonalKeys(PersonalKeyRouting personalKeysParam) {
    this.personalKeys = personalKeysParam;
  }

  /** @param request mención
   * @param actor identidad ya autenticada
   * @return respuesta original, nunca un replay entre alumnos */
  public Optional<AgentMentionService.Response> stored(AgentMentionService.Request request, CallerIdentity actor) {
    validateActor(request, actor);
    return log.find(request.messageId()).flatMap(row -> repeat(row, request, fingerprint(request, actor)));
  }

  /** @param pending datos funcionales
   * @param request mención
   * @param actor identidad confiable
   * @param timeout plazo total
   * @param body recuperación y generación
   * @return respuesta original o repetida */
  public Optional<AgentMentionService.Response> execute(AgentMentionLogPort.Entry pending,
      AgentMentionService.Request request, CallerIdentity actor, Duration timeout,
      Supplier<Optional<AgentMentionService.Response>> body) {
    var cached = stored(request, actor);
    if (cached.isPresent()) {
      return cached;
    }
    String fingerprint = fingerprint(request, actor);
    var protection = new Protection(fingerprint, UUID.randomUUID(), null);
    if (!log.claimProtected(pending, protection)) {
      return log.find(request.messageId()).flatMap(row -> repeat(row, request, fingerprint))
          .or(() -> {
            throw unavailable();
          });
    }
    var before = owner.get();
    owner.set(protection);
    try {
      var attribution = new AiCallAttribution(AiCallDomain.AGENT, UUID.fromString(request.cohortId()), actor.delegatedUserId());
      return gate.invoke(Flow.AGENT_MENTION, LogicalInvocationRequest.agent(actor, attribution, request.messageId(), fingerprint),
          new MultidomainBudgetGate.Plan(timeout, stages(attribution)), body);
    } catch (StudentBudgetRejected failure) {
      if (failure.code() == StudentBudgetRejected.Code.DEPENDENCY_UNAVAILABLE
          || failure.code() == StudentBudgetRejected.Code.OPERATION_UNAVAILABLE) {
        log.releaseProtected(request.messageId(), protection);
        throw failure;
      }
      var rejected = new AgentMentionLogPort.Entry(pending.mention(), "economic_rejected", null,
          List.of(), pending.requestId(), pending.traceparent());
      if (!log.recordProtected(rejected, new Protection(fingerprint, protection.token(), failure.code().name()))) {
        throw new StudentBudgetRejected(StudentBudgetRejected.Code.OPERATION_UNAVAILABLE, failure);
      }
      throw failure;
    } catch (RuntimeException failure) {
      log.releaseProtected(request.messageId(), protection);
      throw failure;
    } finally {
      if (before == null) {
        owner.remove();
      } else {
        owner.set(before);
      }
    }
  }

  // La generación que saldrá primero con la key de un docente no se cotiza
  // contra
  // el saldo del alumno; M1 vuelve a validar la key antes del despacho y, si
  // cae
  // al modelo del sistema, obtiene la capacidad adicional como en el tutor.
  private List<ModelFunction> stages(AiCallAttribution attribution) {
    boolean personalGeneration = personalKeys != null
        && personalKeys.resolve(PersonalKeyUse.AGENT, attribution).isPresent();
    return personalGeneration ? List.of(ModelFunction.EMBEDDING)
        : List.of(ModelFunction.EMBEDDING, ModelFunction.AGENT);
  }

  /** @param entry resultado funcional
   * @return si pertenece al recorrido protegido; falla si perdió su claim */
  public boolean record(AgentMentionLogPort.Entry entry) {
    var protection = owner.get();
    if (protection == null) {
      return false;
    }
    if (ProviderCostScope.current() != null) {
      ProviderCostScope.current().throwIfRejected();
    }
    if (!log.recordProtected(entry, protection)) {
      throw unavailable();
    }
    return true;
  }

  /** El rol declarado no decide por sí solo quién queda exento del saldo.
   * @param request mención
   * @param actor servicio ya autenticado */
  public void validateActor(AgentMentionService.Request request, CallerIdentity actor) {
    UUID student = uuid(request.studentId(), "student_id");
    UUID course = uuid(request.cohortId(), "cohort_id");
    if (actor == null || actor.user() || !student.equals(actor.delegatedUserId())) {
      throw new CodedException(
          CatalogCodes.LLM_DELEGATED_IDENTITY_INVALID, "Identidad económica no verificable");
    }
    var member = memberships.membership(course, student, actor);
    boolean declaredStudent = "student".equalsIgnoreCase(request.senderRole());
    if (declaredStudent && !member.isActiveStudent()) {
      throw new CodedException(
          CatalogCodes.LLM_STUDENT_NOT_ACTIVE,
          ROLE_MISMATCH,
          Map.of("courseId", course.toString(), "studentId", student.toString()));
    }
    if (!declaredStudent && !("teacher".equalsIgnoreCase(request.senderRole()) && member.isActiveCourseTeacher())) {
      throw new CodedException(
          CatalogCodes.LLM_COURSE_NOT_TEACHER, ROLE_MISMATCH, Map.of("courseId", course.toString()));
    }
  }

  private static UUID uuid(String value, String field) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException | NullPointerException invalid) {
      throw new CodedException(
          CatalogCodes.VALIDATION_ERROR,
          "La admisión económica requiere UUID reales",
          Map.of(),
          List.of(CatalogCodes.fieldError(field, CatalogCodes.VALIDATION_INVALID_FORMAT, Map.of())),
          invalid);
    }
  }

  private Optional<AgentMentionService.Response> repeat(AgentMentionLogPort.Recorded row,
      AgentMentionService.Request request, String fingerprint) {
    if (!Objects.equals(row.fingerprint(), fingerprint)
        || !Objects.equals(row.actorUserId(), UUID.fromString(request.studentId()))
        || !Objects.equals(row.courseCohortId(), UUID.fromString(request.cohortId()))) {
      throw unavailable();
    }
    if (row.inProgress()) {
      return Optional.empty();
    }
    if (row.economicError() != null) {
      throw new StudentBudgetRejected(StudentBudgetRejected.Code.valueOf(row.economicError()), null);
    }
    return replay.responseFor(row, request).or(() -> {
      throw unavailable();
    });
  }

  /** @param request contenido íntegro, no el texto truncado para auditoría
   * @param actor servicio autenticado
   * @return huella sin ambigüedad de concatenaciones */
  public static String fingerprint(AgentMentionService.Request request, CallerIdentity actor) {
    var canonical = new StringBuilder();
    for (String value : List.of(actor.serviceId(), request.messageId(), request.cohortId(), request.studentId(),
        request.threadId(), request.senderRole(), request.text())) {
      canonical.append(value.length()).append(':').append(value);
    }
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 requerido por Java", impossible);
    }
  }

  private static StudentBudgetRejected unavailable() {
    return new StudentBudgetRejected(StudentBudgetRejected.Code.OPERATION_UNAVAILABLE, null);
  }
}
