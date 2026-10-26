package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.LogicalInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.MultidomainBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.configuration.MultidomainBudgetSettings.Flow;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

/** Núcleo económico RAG independiente de la coordinación del guard HTTP de #230. */
@Component
public final class RagEconomicGate {
  /** Admisión canónica. */
  private final MultidomainBudgetGate gate;
  /** Inscripción real. */
  private final CourseMembershipPort memberships;
  /** Servicio M2M configurado, nunca identidad derivada de workbench. */
  private final String trustedService;

  /** @param gateParam admisión
   * @param membershipsParam Courses */
  public RagEconomicGate(MultidomainBudgetGate gateParam, CourseMembershipPort membershipsParam) {
    this(gateParam, membershipsParam, "practice-service");
  }

  /** @param gateParam admisión
   * @param membershipsParam Courses
   * @param trustedServiceParam servicio configurado */
  @Autowired
  public RagEconomicGate(MultidomainBudgetGate gateParam, CourseMembershipPort membershipsParam,
      @Value("${llm.rag.trusted-service:practice-service}") String trustedServiceParam) {
    gate = gateParam;
    memberships = membershipsParam;
    trustedService = trustedServiceParam;
  }

  /** @param course cohorte
   * @return habilitación explícita */
  public boolean enabled(UUID course) {
    return gate.enforces(Flow.RAG_CHAT, course);
  }

  /** El docente conserva el recorrido institucional, sin cargar al alumno del body.
   * @param course cohorte
   * @param actor identidad del consumidor
   * @return si Courses acredita un docente activo */
  public boolean institutional(UUID course, CallerIdentity actor) {
    return actor != null && actor.delegatedUserId() != null
        && memberships.membership(course, actor.delegatedUserId(), actor).isActiveCourseTeacher();
  }

  /** @param request consulta
   * @param actor identidad autenticada por el consumidor
   * @throws CodedException 403 sin identidad verificable o sin inscripción activa */
  public void validate(RagChatService.Request request, CallerIdentity actor) {
    if (actor == null || actor.user() || !trustedService.equals(actor.serviceId()) || request.learnerId() == null
        || !request.learnerId().equals(actor.delegatedUserId())) {
      throw new CodedException(
          CatalogCodes.LLM_DELEGATED_IDENTITY_INVALID, "Identidad económica RAG no verificable");
    }
    if (!memberships.membership(request.courseCohortId(), request.learnerId(), actor).isActiveStudent()) {
      throw new CodedException(
          CatalogCodes.LLM_STUDENT_NOT_ACTIVE,
          "El alumno no pertenece a la cohorte",
          Map.of("courseId", request.courseCohortId().toString(), "studentId", request.learnerId().toString()));
    }
  }

  /** @param request consulta
   * @param actor identidad
   * @param key idempotencia funcional
   * @param fingerprint contenido íntegro
   * @param timeout plazo del flujo */
  public record Call(RagChatService.Request request, CallerIdentity actor, UUID key,
      String fingerprint, Duration timeout) { }

  /** @param call identidad, contenido y plazo
   * @param body embedding y generación
   * @return respuesta original */
  public RagChatService.Response invoke(Call call, Supplier<RagChatService.Response> body) {
    var request = call.request();
    var attribution = new AiCallAttribution(AiCallDomain.RAG, request.courseCohortId(), request.learnerId());
    return gate.invoke(Flow.RAG_CHAT, LogicalInvocationRequest.rag(call.actor(), attribution, call.key(), call.fingerprint()),
        new MultidomainBudgetGate.Plan(call.timeout(), List.of(ModelFunction.EMBEDDING, ModelFunction.TUTOR)), body);
  }
}
