package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.ActiveStudentAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatSources;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentEnablementService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentMentionLimits;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Chat 1 a 1 del agente del curso con cada alumno, para el widget de la vista
 * del curso: lo abre solo el alumno activo del curso, por sí mismo, y cada
 * curso tiene su propio chat. Responde con el material que el alumno tiene
 * disponible para ver; el corte por cuota diaria o por créditos llega como 429
 * ({@code LLM_QUOTA_EXCEEDED} o {@code LLM_AI_BALANCE_EXHAUSTED}). */
@RestController
@RequestMapping("${app.api.private-path}/courses/{courseId}/agent/chat")
public class AgentChatController {
  /** Fuentes propias que acepta el cuaderno en una pregunta. */
  private static final int MAX_OWN_SOURCES = 10;
  /** Chat del agente. */
  private final AgentChatService chat;
  /** Alumno activo del curso. */
  private final ActiveStudentAuthorization students;
  /** Agente habilitado por el docente en el curso. */
  private final AgentEnablementService enablement;
  /** IA habilitada en el curso. */
  private final CourseAiGuard guard;
  /** {@code llm.agent.chat.enabled}. */
  private final boolean enabled;
  /** Conversaciones: la burbuja escribe en la más reciente del alumno. */
  private final NotebookConversationService conversations;

  /** @param chatParam chat del agente
   * @param studentsParam autorización del alumno
   * @param enablementParam agente habilitado por curso
   * @param guardParam IA del curso
   * @param enabledParam si el chat está prendido
   * @param conversationsParam conversaciones del alumno */
  public AgentChatController(AgentChatService chatParam, ActiveStudentAuthorization studentsParam,
      AgentEnablementService enablementParam, CourseAiGuard guardParam,
      @Value("${llm.agent.chat.enabled:true}") boolean enabledParam,
      NotebookConversationService conversationsParam) {
    this.chat = chatParam;
    this.students = studentsParam;
    this.enablement = enablementParam;
    this.guard = guardParam;
    this.enabled = enabledParam;
    this.conversations = conversationsParam;
  }

  /** @param courseId curso
   * @return si el chat responde en el curso, cuántas preguntas le quedan hoy y
   *     los últimos mensajes */
  // Mismos roles que el resto de llm.conversation.*: la ruta la restringe al
  // alumno activo del curso (ActiveStudentAuthorization).
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.read", legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping
  public ChatView get(@PathVariable UUID courseId) {
    CallerIdentity student = student(courseId);
    boolean available = available(courseId);
    // Si el agente no responde, abrir la burbuja no crea una conversación.
    List<MessageView> messages = available
        ? chat.history(courseId, student, conversations.resolve(courseId, student, null)).stream()
            .map(MessageView::of).toList()
        : List.of();
    return new ChatView(available, chat.remainingQuestions(courseId, student.delegatedUserId()), messages);
  }

  /** @param courseId curso
   * @return las fuentes del material que el alumno tiene disponible, para
   *     elegir en cuáles se basa el agente; 409 si el agente no responde en
   *     el curso, como al preguntar */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.read", legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/materials")
  public SourcesView materials(@PathVariable UUID courseId) {
    CallerIdentity student = student(courseId);
    requireAvailable(courseId);
    return new SourcesView(chat.sources(courseId, student).stream().map(SourceView::of).toList());
  }

  /** @param courseId curso
   * @param idempotencyKey clave del turno: un reintento con la misma clave
   *     devuelve la misma respuesta sin volver a preguntarle al modelo
   * @param request pregunta del alumno
   * @return la pregunta y la respuesta, ya guardadas */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.write", legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/messages")
  public TurnView ask(@PathVariable UUID courseId,
      @RequestHeader(value = "Idempotency-Key", required = false) UUID idempotencyKey,
      @Valid @RequestBody Question request) {
    CallerIdentity student = student(courseId);
    requireAvailable(courseId);
    var ask = new AgentChatService.Ask(request.text(), request.documentIds(), List.of(), false,
        conversations.resolve(courseId, student, null));
    var turn = chat.ask(courseId, student, ask, idempotencyKey);
    return new TurnView(MessageView.of(turn.question()), MessageView.of(turn.reply()));
  }

  private CallerIdentity student(UUID courseId) {
    GatewayUserSupport.requireHumanAccount();
    return students.require(courseId, HumanPrincipalSupport.requireUser());
  }

  private boolean available(UUID courseId) {
    return enabled && enablement.isEnabled(courseId) && guard.allows(courseId);
  }

  // Mismo corte para preguntar y para listar las fuentes: un agente que no
  // responde no ofrece fuentes para elegir.
  private void requireAvailable(UUID courseId) {
    if (!available(courseId)) {
      throw LlmErrorCode.LLM_AGENT_CHAT_UNAVAILABLE.exception("El agente no está disponible en este curso",
          Map.of("courseId", courseId.toString()));
    }
  }

  /** @param text pregunta del alumno
   * @param documentIds fuentes en las que se basa el agente; sin el campo,
   *     todo el material disponible
   * @param ownSourceIds fuentes propias del alumno en el cuaderno
   * @param conversationId conversación del cuaderno; la burbuja la ignora */
  public record Question(
      @NotBlank(message = "text es obligatorio")
      @Size(max = AgentMentionLimits.CHAT_QUESTION_MAX_CHARS,
          message = "text admite hasta " + AgentMentionLimits.CHAT_QUESTION_MAX_CHARS + " caracteres")
      String text,
      @JsonProperty("document_ids")
      @Size(max = AgentMentionLimits.CHAT_MAX_SOURCES,
          message = "document_ids admite hasta " + AgentMentionLimits.CHAT_MAX_SOURCES + " fuentes")
      List<@NotNull UUID> documentIds,
      @JsonProperty("own_source_ids")
      @Size(max = MAX_OWN_SOURCES, message = "own_source_ids admite hasta " + MAX_OWN_SOURCES + " fuentes")
      List<@NotNull UUID> ownSourceIds,
      @JsonProperty("conversation_id") UUID conversationId) {

    /** Constructor sin fuentes propias, para compatibilidad.
     * @param textParam texto
     * @param documentIdsParam documentos */
    public Question(String textParam, List<UUID> documentIdsParam) {
      this(textParam, documentIdsParam, null, null);
    }

    /** Constructor sin conversación: la de por defecto.
     * @param textParam texto
     * @param documentIdsParam documentos
     * @param ownSourceIdsParam fuentes propias */
    public Question(String textParam, List<UUID> documentIdsParam, List<UUID> ownSourceIdsParam) {
      this(textParam, documentIdsParam, ownSourceIdsParam, null);
    }
  }

  /** @param items fuentes del material disponible, por unidad y por nombre */
  public record SourcesView(List<SourceView> items) { }

  /** @param id documento, el que acepta {@code document_ids}
   * @param name nombre visible
   * @param unit título de su unidad, o {@code null} */
  public record SourceView(UUID id, String name, String unit) {
    static SourceView of(AgentChatSources.Source source) {
      return new SourceView(source.id(), source.name(), source.unit());
    }
  }

  /** @param available si el agente responde en el curso
   * @param remainingQuestions interacciones que le quedan, o null con su key
   * @param messages últimos mensajes, del más viejo al más nuevo */
  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
  public record ChatView(boolean available,
      @JsonProperty("remaining_questions") Integer remainingQuestions, List<MessageView> messages) { }

  /** @param question pregunta del alumno
   * @param reply respuesta del agente */
  public record TurnView(MessageView question, MessageView reply) { }

  /** @param id mensaje
   * @param role student o agent
   * @param text texto
   * @param kind material, course_topic, small_talk u off_topic
   * @param citations fuentes del material
   * @param createdAt cuándo se escribió
   * @param plan plan de un resumen del cuaderno (SDD 22); no aparece si no tiene */
  public record MessageView(UUID id, String role, String text, String kind, List<CitationView> citations,
      @JsonProperty("created_at") OffsetDateTime createdAt,
      @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
      SummaryPlanView plan) {
    static MessageView of(AgentChatPort.Message message) {
      return of(message, null);
    }

    static MessageView of(AgentChatPort.Message message, SummaryPlanView plan) {
      return new MessageView(message.id(), message.role(), message.content(), message.kind(),
          message.citations().stream().map(CitationView::of).toList(), message.createdAt(), plan);
    }
  }

  /** @param documentId documento citado
   * @param documentName nombre del documento
   * @param pageNumber página
   * @param excerpt extracto
   * @param origin origen de la fuente: course u own */
  public record CitationView(@JsonProperty("document_id") UUID documentId,
      @JsonProperty("document_name") String documentName, @JsonProperty("page_number") int pageNumber,
      String excerpt, String origin) {
    static CitationView of(AgentChatPort.Citation citation) {
      return new CitationView(citation.documentId(), citation.documentName(), citation.pageNumber(),
          citation.excerpt(), citation.origin() != null ? citation.origin() : "course");
    }
  }
}
