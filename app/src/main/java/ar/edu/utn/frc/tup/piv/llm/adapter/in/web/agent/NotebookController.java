package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportedMediaTypes;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Cuaderno del alumno: el chat del agente del curso con las fuentes que el
 * alumno elige, como un cuaderno de estudio. Es el mismo agente, la misma
 * cuota y el mismo historial que el chat ({@link AgentChatController}); acá
 * responde estricto con las fuentes y con tono pedagógico. Solo el alumno
 * activo del curso, por sí mismo. */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/notebook")
public class NotebookController {
  /** Respuestas, fuentes y cuota del agente. */
  private final AgentChatService chat;
  /** Alumno activo del curso. */
  private final ActiveStudentAuthorization students;
  /** Habilitación del agente en el curso. */
  private final AgentEnablementService enablement;
  /** Modo de IA del curso. */
  private final CourseAiGuard guard;
  /** Activación y límites del cuaderno. */
  private final NotebookSettings settings;

  /** @param chatParam respuestas, fuentes y cuota del agente
   * @param studentsParam alumno activo del curso
   * @param enablementParam habilitación del agente en el curso
   * @param guardParam modo de IA del curso
   * @param settingsParam activación y límites del cuaderno */
  public NotebookController(AgentChatService chatParam, ActiveStudentAuthorization studentsParam,
      AgentEnablementService enablementParam, CourseAiGuard guardParam, NotebookSettings settingsParam) {
    this.chat = chatParam;
    this.students = studentsParam;
    this.enablement = enablementParam;
    this.guard = guardParam;
    this.settings = settingsParam;
  }

  /** @param courseId cohorte
   * @return si el cuaderno responde, las preguntas que le quedan hoy y sus límites */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.read", legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping
  public InfoView info(@PathVariable UUID courseId) {
    CallerIdentity student = student(courseId);
    UUID learner = student.delegatedUserId();
    var types = SupportedMediaTypes.ALL.stream().sorted().toList();
    return new InfoView(available(courseId), chat.remainingQuestions(learner), chat.dailyQuota(learner),
        new LimitsView(settings.maxOwnSources(), settings.maxFileBytes(), types));
  }

  /** @param courseId cohorte
   * @return las fuentes del material que el alumno tiene disponible y puede elegir */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.read", legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/sources")
  public SourcesView sources(@PathVariable UUID courseId) {
    CallerIdentity student = student(courseId);
    requireAvailable(courseId);
    var items = chat.sources(courseId, student).stream()
        .map(source -> new SourceView(source.id(), source.name(), "course", source.kind(), source.unit(),
            "ready", List.of(), null))
        .toList();
    return new SourcesView(items, List.of());
  }

  /** @param courseId cohorte
   * @param idempotencyKey clave del turno: repetirla devuelve el turno guardado
   * @param request pregunta y fuentes elegidas
   * @return la pregunta y la respuesta guardadas */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.write", legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/messages")
  public AgentChatController.TurnView ask(@PathVariable UUID courseId,
      @RequestHeader(value = "Idempotency-Key", required = false) UUID idempotencyKey,
      @Valid @RequestBody AgentChatController.Question request) {
    CallerIdentity student = student(courseId);
    requireAvailable(courseId);
    var ask = new AgentChatService.Ask(request.text(), request.documentIds(), true);
    var turn = chat.ask(courseId, student, ask, idempotencyKey);
    return new AgentChatController.TurnView(
        AgentChatController.MessageView.of(turn.question()), AgentChatController.MessageView.of(turn.reply()));
  }

  private CallerIdentity student(UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    return students.require(courseId, HumanPrincipalSupport.requireUser());
  }

  // Un curso sin IA, o con el agente apagado, no ofrece el cuaderno.
  private boolean available(UUID courseId) {
    return settings.enabled() && enablement.isEnabled(courseId) && guard.allows(courseId);
  }

  private void requireAvailable(UUID courseId) {
    if (!available(courseId)) {
      throw LlmErrorCode.LLM_AGENT_CHAT_UNAVAILABLE.exception("El cuaderno no está disponible en este curso",
          Map.of("courseId", courseId.toString()));
    }
  }

  /** @param available si el cuaderno responde en el curso
   * @param remainingQuestions preguntas que le quedan hoy al alumno
   * @param dailyQuota preguntas que puede hacer por día
   * @param limits límites de las fuentes propias */
  public record InfoView(
      boolean available,
      @JsonProperty("remaining_questions") int remainingQuestions,
      @JsonProperty("daily_quota") int dailyQuota,
      LimitsView limits) { }

  /** @param maxOwnSources fuentes propias por cuaderno
   * @param maxFileBytes tamaño máximo de un archivo propio, en bytes
   * @param acceptedTypes tipos de archivo que se leen */
  public record LimitsView(
      @JsonProperty("max_own_sources") int maxOwnSources,
      @JsonProperty("max_file_bytes") long maxFileBytes,
      @JsonProperty("accepted_types") List<String> acceptedTypes) { }

  /** @param items fuentes del curso y propias
   * @param labels etiquetas del alumno */
  public record SourcesView(List<SourceView> items, List<LabelView> labels) { }

  // Una fuente del cuaderno. origin: course u own; kind: file, link, video u
  // other; state: queued, running, ready o failed; unit y failure, nullables.
  public record SourceView(UUID id, String name, String origin, String kind, String unit, String state,
      List<String> labels, FailureView failure) { }

  /** @param message qué pasó, en lenguaje natural
   * @param retryable si volver a intentar puede servir */
  public record FailureView(String message, boolean retryable) { }

  /** @param id etiqueta
   * @param name nombre
   * @param color color elegido, o {@code null} */
  public record LabelView(UUID id, String name, String color) { }
}
