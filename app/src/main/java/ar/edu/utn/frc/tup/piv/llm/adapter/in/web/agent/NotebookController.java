package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookUploads;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Locale;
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
  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Límites del cuaderno. */
  private final NotebookSettings settings;
  /** Fuentes propias del alumno. */
  private final NotebookSourceService own;

  /** @param chatParam respuestas, fuentes y cuota del agente
   * @param accessParam quién puede abrir el cuaderno y dónde
   * @param settingsParam límites del cuaderno
   * @param ownParam fuentes propias del alumno */
  public NotebookController(AgentChatService chatParam, NotebookAccess accessParam,
      NotebookSettings settingsParam, NotebookSourceService ownParam) {
    this.chat = chatParam;
    this.access = accessParam;
    this.settings = settingsParam;
    this.own = ownParam;
  }

  /** @param courseId cohorte
   * @return si el cuaderno responde, las preguntas que le quedan hoy y sus límites */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.read", legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping
  public InfoView info(@PathVariable UUID courseId) {
    CallerIdentity student = access.student(courseId);
    UUID learner = student.delegatedUserId();
    var types = List.copyOf(NotebookUploads.acceptedTypes());
    return new InfoView(access.available(courseId), chat.remainingQuestions(learner), chat.dailyQuota(learner),
        new LimitsView(settings.maxOwnSources(), settings.maxFileBytes(), types));
  }

  /** @param courseId cohorte
   * @return las fuentes del material que el alumno tiene disponible y puede elegir */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.conversation.read", legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/sources")
  public SourcesView sources(@PathVariable UUID courseId) {
    CallerIdentity student = access.student(courseId);
    access.requireAvailable(courseId);
    var items = new java.util.ArrayList<SourceView>(chat.sources(courseId, student).stream()
        .map(source -> new SourceView(source.id(), source.name(), "course", source.kind(), source.unit(),
            "ready", List.of(), null))
        .toList());
    own.list(courseId, student).stream().map(SourceView::ofOwn).forEach(items::add);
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
    CallerIdentity student = access.student(courseId);
    access.requireAvailable(courseId);
    var ask = new AgentChatService.Ask(request.text(), request.documentIds(), true);
    var turn = chat.ask(courseId, student, ask, idempotencyKey);
    return new AgentChatController.TurnView(
        AgentChatController.MessageView.of(turn.question()), AgentChatController.MessageView.of(turn.reply()));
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
      List<String> labels, FailureView failure) {
    /** @param source fuente propia del alumno
     * @return cómo se ve en el listado */
    static SourceView ofOwn(NotebookSource source) {
      var failure = source.failure();
      return new SourceView(source.id(), source.name(), "own", source.kind().name().toLowerCase(Locale.ROOT),
          null, source.state().name().toLowerCase(Locale.ROOT), List.of(),
          failure == null ? null : new FailureView(failure.message(), failure.retryable()));
    }
  }

  /** @param message qué pasó, en lenguaje natural
   * @param retryable si volver a intentar puede servir */
  public record FailureView(String message, boolean retryable) { }

  /** @param id etiqueta
   * @param name nombre
   * @param color color elegido, o {@code null} */
  public record LabelView(UUID id, String name, String color) { }
}
