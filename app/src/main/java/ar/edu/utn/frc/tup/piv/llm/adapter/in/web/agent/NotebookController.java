package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.agent;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatService;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.AgentChatSources;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatConversationPort.Conversation;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookConversationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookLabelService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookSourceService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookStatusService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfService;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.SummaryPlanService;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentChatPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPlanPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookUploads;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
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
  /** Permiso de lectura del chat del agente. */
  private static final String CONVERSATION_READ = "llm.conversation.read";
  /** Permiso de escritura del chat del agente. */
  private static final String CONVERSATION_WRITE = "llm.conversation.write";
  /** Largo máximo del nombre de una etiqueta. */
  private static final int MAX_LABEL_NAME_CHARS = 60;
  /** Largo máximo del título de una conversación. */
  private static final int MAX_CONVERSATION_TITLE_CHARS = 120;
  /** Largo máximo del color de una etiqueta. */
  private static final int MAX_LABEL_COLOR_CHARS = 16;
  /** Respuestas, fuentes y cuota del agente. */
  private final AgentChatService chat;
  /** Quién puede abrir el cuaderno y dónde. */
  private final NotebookAccess access;
  /** Límites, interacciones, créditos y key con la que responde. */
  private final NotebookStatusService status;
  /** Fuentes propias del alumno. */
  private final NotebookSourceService own;
  /** Gestión de etiquetas. */
  private final NotebookLabelService labels;
  /** Conversaciones del alumno en el cuaderno. */
  private final NotebookConversationService conversations;
  /** Planes de los resúmenes (SDD 22), o {@code null} si no están desplegados. */
  private final SummaryPlanService plans;
  /** PDF de los resúmenes (SDD 22), o {@code null} si no están desplegados. */
  private NotebookPdfService pdfs;

  /** @param chatParam respuestas, fuentes y cuota del agente
   * @param accessParam quién puede abrir el cuaderno y dónde
   * @param statusParam límites, interacciones, créditos y key
   * @param ownParam fuentes propias del alumno
   * @param labelsParam etiquetas del cuaderno
   * @param conversationsParam conversaciones del cuaderno */
  public NotebookController(AgentChatService chatParam, NotebookAccess accessParam,
      NotebookStatusService statusParam, NotebookSourceService ownParam, NotebookLabelService labelsParam,
      NotebookConversationService conversationsParam) {
    this(chatParam, accessParam, statusParam, ownParam, labelsParam, conversationsParam, null);
  }

  /** @param chatParam respuestas, fuentes y cuota del agente
   * @param accessParam quién puede abrir el cuaderno y dónde
   * @param statusParam límites, interacciones, créditos y key
   * @param ownParam fuentes propias del alumno
   * @param labelsParam etiquetas del cuaderno
   * @param conversationsParam conversaciones del cuaderno
   * @param plansParam planes de los resúmenes */
  @org.springframework.beans.factory.annotation.Autowired
  public NotebookController(AgentChatService chatParam, NotebookAccess accessParam,
      NotebookStatusService statusParam, NotebookSourceService ownParam, NotebookLabelService labelsParam,
      NotebookConversationService conversationsParam, SummaryPlanService plansParam) {
    this.chat = chatParam;
    this.access = accessParam;
    this.status = statusParam;
    this.own = ownParam;
    this.labels = labelsParam;
    this.conversations = conversationsParam;
    this.plans = plansParam;
  }

  /** Suma los PDF de los resúmenes: hojas en el listado y límites en la info.
   * @param pdfsParam PDF de los resúmenes */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  public void usePdfs(NotebookPdfService pdfsParam) {
    this.pdfs = pdfsParam;
  }

  /** @param courseId cohorte
   * @return si responde, sus límites, las interacciones, los créditos y la key */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping
  public InfoView info(@PathVariable UUID courseId) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    var types = List.copyOf(NotebookUploads.acceptedTypes());
    var files = own.fileLimits(courseId);
    var settings = status.settings();
    // El total sigue siendo de todas las fuentes propias, como ya lo lee el front.
    var limits = new LimitsView(files.maxFiles() + files.maxLinksAndNotes(), files.maxFileBytes(), types,
        settings.maxNoteChars(), files.maxFiles(), files.maxLinksAndNotes());
    var current = status.status(courseId, student);
    return new InfoView(access.available(courseId), NotebookStatusView.Quota.of(current.usage()), limits,
        NotebookStatusView.Usage.of(current.usage()), NotebookStatusView.Credits.of(current.credits()),
        NotebookStatusView.Key.of(current.key(), current.studentDailyLimit()),
        pdfs == null ? null : PdfView.of(pdfs.status(courseId, student)));
  }

  /** @param courseId cohorte
   * @return las fuentes del material que el alumno tiene disponible y puede elegir */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/sources")
  public SourcesView sources(@PathVariable UUID courseId) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var items = new java.util.ArrayList<SourceView>(chat.sources(courseId, student).stream()
        .map(SourceView::ofCourse)
        .toList());
    var ownList = own.list(courseId, student);
    var sourceIds = ownList.stream().map(NotebookSource::id).toList();
    var labelMap = labels.labelNamesBySources(courseId, student, sourceIds);
    var originals = own.withOriginal(courseId, student, sourceIds);
    var pdfPages = pdfs == null ? java.util.Map.<UUID, Integer>of()
        : pdfs.pages(courseId, student.delegatedUserId(), ownList.stream()
            .filter(source -> source.kind() == NotebookSourceKind.PDF).map(NotebookSource::id).toList());
    ownList.stream()
        .map(s -> SourceView.ofOwn(s, labelMap.getOrDefault(s.id(), List.of()), originals.contains(s.id()),
            pdfPages.get(s.id())))
        .forEach(items::add);
    var labelViews = labels.list(courseId, student).stream()
        .map(l -> new LabelView(l.id(), l.name(), l.color())).toList();
    return new SourcesView(items, labelViews);
  }

  /** @param courseId cohorte
   * @param idempotencyKey clave del turno: repetirla devuelve el turno guardado
   * @param request pregunta y fuentes elegidas
   * @return la pregunta y la respuesta guardadas */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/messages")
  public AgentChatController.TurnView ask(@PathVariable UUID courseId,
      @RequestHeader(value = "Idempotency-Key", required = false) UUID idempotencyKey,
      @Valid @RequestBody AgentChatController.Question request) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    UUID conversationId = conversations.resolve(courseId, student, request.conversationId());
    var ask = new AgentChatService.Ask(request.text(), request.documentIds(), request.ownSourceIds(), true,
        conversationId);
    var turn = chat.ask(courseId, student, ask, idempotencyKey);
    var withPlans = views(courseId, student, List.of(turn.question(), turn.reply()));
    return new AgentChatController.TurnView(withPlans.get(0), withPlans.get(1));
  }

  /** @param courseId cohorte
   * @param conversationId conversación, o sin el parámetro la más reciente
   * @return los últimos mensajes de la conversación y las preguntas que
   *     le quedan hoy */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/messages")
  public AgentChatController.ChatView messages(@PathVariable UUID courseId,
      @RequestParam(value = "conversation_id", required = false) UUID conversationId) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    UUID resolved = conversations.resolve(courseId, student, conversationId);
    return new AgentChatController.ChatView(true, status.remaining(courseId, student),
        views(courseId, student, chat.history(courseId, student, resolved)));
  }

  // Los resúmenes llevan su plan; el resto de los mensajes, nada nuevo.
  private List<AgentChatController.MessageView> views(UUID courseId, CallerIdentity student,
      List<AgentChatPort.Message> messages) {
    List<UUID> summaries = messages.stream().filter(message -> NotebookSummary.isSummary(message.kind()))
        .map(AgentChatPort.Message::id).toList();
    var found = plans == null || summaries.isEmpty() ? java.util.Map.<UUID, SummaryPlanPort.Stored>of()
        : plans.plans(courseId, student.delegatedUserId(), summaries);
    return messages.stream().map(message -> AgentChatController.MessageView.of(message,
        found.containsKey(message.id()) ? SummaryPlanView.of(found.get(message.id())) : null)).toList();
  }

  /** @param courseId cohorte
   * @return conversaciones del alumno, la más reciente primero; siempre al
   *     menos una */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/conversations")
  public List<ConversationView> listConversations(@PathVariable UUID courseId) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    return conversations.list(courseId, student).stream().map(ConversationView::of).toList();
  }

  /** @param courseId cohorte
   * @param request título de la conversación
   * @return conversación creada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/conversations")
  public org.springframework.http.ResponseEntity<ConversationView> createConversation(
      @PathVariable UUID courseId, @Valid @RequestBody ConversationRequest request) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var created = conversations.create(courseId, student, request.title());
    return org.springframework.http.ResponseEntity.status(org.springframework.http.HttpStatus.CREATED)
        .body(ConversationView.of(created));
  }

  /** @param courseId cohorte
   * @param conversationId conversación
   * @param request título nuevo
   * @return conversación renombrada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @org.springframework.web.bind.annotation.PatchMapping("/conversations/{conversationId}")
  public ConversationView renameConversation(@PathVariable UUID courseId, @PathVariable UUID conversationId,
      @Valid @RequestBody ConversationRequest request) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    return ConversationView.of(conversations.rename(courseId, student, conversationId, request.title()));
  }

  /** @param courseId cohorte
   * @param conversationId conversación; si era la última, queda una vacía
   * @return 204 sin contenido */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @org.springframework.web.bind.annotation.DeleteMapping("/conversations/{conversationId}")
  public org.springframework.http.ResponseEntity<Void> deleteConversation(@PathVariable UUID courseId,
      @PathVariable UUID conversationId) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    conversations.delete(courseId, student, conversationId);
    return org.springframework.http.ResponseEntity.noContent().build();
  }

  /** @param courseId cohorte
   * @return listado de etiquetas del cuaderno */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_READ, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @GetMapping("/labels")
  public List<LabelView> listLabels(@PathVariable UUID courseId) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    return labels.list(courseId, student).stream()
        .map(l -> new LabelView(l.id(), l.name(), l.color())).toList();
  }

  /** @param courseId cohorte
   * @param request datos de la etiqueta
   * @return etiqueta creada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @PostMapping("/labels")
  public org.springframework.http.ResponseEntity<LabelView> createLabel(@PathVariable UUID courseId,
      @Valid @RequestBody CreateLabelRequest request) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var label = labels.create(courseId, student, request.name(), request.color());
    return org.springframework.http.ResponseEntity.status(org.springframework.http.HttpStatus.CREATED)
        .body(new LabelView(label.id(), label.name(), label.color()));
  }

  /** @param courseId cohorte
   * @param labelId identificador de la etiqueta
   * @param request nuevo nombre y color
   * @return etiqueta actualizada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @org.springframework.web.bind.annotation.PatchMapping("/labels/{labelId}")
  public LabelView updateLabel(@PathVariable UUID courseId, @PathVariable UUID labelId,
      @Valid @RequestBody UpdateLabelRequest request) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    var label = labels.update(courseId, student, labelId, request.name(), request.color());
    return new LabelView(label.id(), label.name(), label.color());
  }

  /** @param courseId cohorte
   * @param labelId identificador de la etiqueta
   * @return 204 sin contenido */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = CONVERSATION_WRITE, legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE})
  @org.springframework.web.bind.annotation.DeleteMapping("/labels/{labelId}")
  public org.springframework.http.ResponseEntity<Void> deleteLabel(@PathVariable UUID courseId,
      @PathVariable UUID labelId) {
    CallerIdentity student = access.requireHumanStudent(courseId);
    access.requireAvailable(courseId);
    labels.delete(courseId, student, labelId);
    return org.springframework.http.ResponseEntity.noContent().build();
  }

  /** @param title título de la conversación */
  public record ConversationRequest(
      @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = MAX_CONVERSATION_TITLE_CHARS)
      String title) { }

  /** @param id conversación
   * @param title título que ve el alumno
   * @param createdAt cuándo se creó
   * @param updatedAt cuándo tuvo su último turno
   * @param pinnedAt cuándo la fijó el alumno, o {@code null} */
  public record ConversationView(UUID id, String title, @JsonProperty("created_at") OffsetDateTime createdAt,
      @JsonProperty("updated_at") OffsetDateTime updatedAt, @JsonProperty("pinned_at") OffsetDateTime pinnedAt) {
    static ConversationView of(Conversation conversation) {
      return new ConversationView(conversation.id(), conversation.title(), conversation.createdAt(),
          conversation.updatedAt(), conversation.pinnedAt());
    }
  }

  /** @param name nombre de la etiqueta
   * @param color color opcional */
  public record CreateLabelRequest(
      @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = MAX_LABEL_NAME_CHARS) String name,
      @jakarta.validation.constraints.Size(max = MAX_LABEL_COLOR_CHARS) String color) { }

  /** @param name nuevo nombre
   * @param color nuevo color */
  public record UpdateLabelRequest(
      @jakarta.validation.constraints.Size(max = MAX_LABEL_NAME_CHARS) String name,
      @jakarta.validation.constraints.Size(max = MAX_LABEL_COLOR_CHARS) String color) { }

  /** @param available si el cuaderno responde en el curso
   * @param quota interacciones que le quedan y por período; null con su key
   * @param limits límites de las fuentes propias
   * @param usage interacciones del período y cuándo se restablecen
   * @param credits créditos del alumno, o null con su key
   * @param key con qué key responde
   * @param pdf lo que necesita el modal del PDF (SDD 22), o null si no está desplegado */
  public record InfoView(boolean available, @JsonUnwrapped NotebookStatusView.Quota quota, LimitsView limits,
      NotebookStatusView.Usage usage, NotebookStatusView.Credits credits, NotebookStatusView.Key key,
      PdfView pdf) {
    /** Sin PDF.
     * @param availableParam si responde
     * @param quotaParam preguntas que le quedan
     * @param limitsParam límites
     * @param usageParam interacciones
     * @param creditsParam créditos
     * @param keyParam key con la que responde */
    public InfoView(boolean availableParam, NotebookStatusView.Quota quotaParam, LimitsView limitsParam,
        NotebookStatusView.Usage usageParam, NotebookStatusView.Credits creditsParam,
        NotebookStatusView.Key keyParam) {
      this(availableParam, quotaParam, limitsParam, usageParam, creditsParam, keyParam, null);
    }

    /** @return interacciones que le quedan, o {@code null} con su key */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Integer remainingQuestions() {
      return quota.remainingQuestions();
    }

    /** @return interacciones por período, o {@code null} con su key */
    @com.fasterxml.jackson.annotation.JsonIgnore
    public Integer dailyQuota() {
      return quota.dailyQuota();
    }
  }

  /** @param maxOwnSources total de fuentes propias: archivos más links y notas
   * @param maxFileBytes tamaño máximo de un archivo propio, en bytes
   * @param acceptedTypes tipos de archivo que se leen
   * @param maxNoteChars largo máximo de una nota propia, en caracteres
   * @param maxFiles archivos propios que puede tener, de cualquier tipo
   * @param maxLinksAndNotes links y notas propios que puede tener */
  public record LimitsView(
      @JsonProperty("max_own_sources") int maxOwnSources,
      @JsonProperty("max_file_bytes") long maxFileBytes,
      @JsonProperty("accepted_types") List<String> acceptedTypes,
      @JsonProperty("max_note_chars") int maxNoteChars,
      @JsonProperty("max_files") int maxFiles,
      @JsonProperty("max_links_and_notes") int maxLinksAndNotes) { }

  /** @param items fuentes del curso y propias
   * @param labels etiquetas del alumno */
  public record SourcesView(List<SourceView> items, List<LabelView> labels) { }

  /** Lo que el modal del PDF necesita (SDD 22).
   * @param enabled si el alumno puede crear un PDF
   * @param maxPages hojas máximas, o {@code null} si paga con su key
   * @param technicalMaxPages guarda técnica, que solo se muestra al pasarla
   * @param pagesPerInteraction hojas que cuestan una interacción */
  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
  public record PdfView(boolean enabled, @JsonProperty("max_pages") Integer maxPages,
      @JsonProperty("technical_max_pages") int technicalMaxPages,
      @JsonProperty("pages_per_interaction") int pagesPerInteraction) {
    static PdfView of(NotebookPdfService.Status status) {
      return new PdfView(status.enabled(), status.maxPages(), status.technicalMaxPages(),
          status.pagesPerInteraction());
    }
  }

  // Una fuente del cuaderno. origin: course u own; kind: file, link, video, note u
  // other; state: queued, running, ready o failed; unit y failure, nullables;
  // generated: nota guardada desde un resumen del agente.
  // content_id: identidad del material en Cursos, solo en una fuente del curso
  // que viene de Cursos; null en una fuente propia. url: dirección de un link o
  // video propio; null en lo demás. El JSON queda plano.
  public record SourceView(@JsonUnwrapped Identity identity, @JsonUnwrapped Placement placement,
      @JsonUnwrapped Status status, @JsonUnwrapped Download download) {
    /** Sin descarga: una fuente del curso o una propia que no es un PDF generado.
     * @param identityParam id, nombre, origen y tipo
     * @param placementParam unidad, content_id y dirección
     * @param statusParam estado, etiquetas, fallo y si es generada */
    public SourceView(Identity identityParam, Placement placementParam, Status statusParam) {
      this(identityParam, placementParam, statusParam, Download.NONE);
    }

    /** Un PDF generado (SDD 22): sus hojas y la ruta de descarga, relativa al cuaderno del curso;
     * {@code null} en las demás fuentes y en un PDF que todavía se genera.
     * @param pageCount hojas
     * @param downloadUrl ruta de descarga */
    public record Download(@JsonProperty("page_count") Integer pageCount,
        @JsonProperty("download_url") String downloadUrl) {
      /** Sin descarga. */
      public static final Download NONE = new Download(null, null);
    }

    /** @param id fuente
     * @param name nombre visible
     * @param origin course u own
     * @param kind file, link, video, note u other */
    public record Identity(UUID id, String name, String origin, String kind) { }

    /** @param unit título de la unidad de una fuente del curso, o {@code null}
     * @param contentId identidad del material en Cursos, o {@code null}
     * @param url dirección de un link o video propio, o {@code null} */
    public record Placement(String unit, @JsonProperty("content_id") String contentId, String url) { }

    /** @param state queued, running, ready o failed
     * @param labels etiquetas puestas en la fuente
     * @param failure por qué falló una fuente propia, o {@code null}
     * @param generated nota guardada desde un resumen del agente
     * @param hasOriginal si el archivo original está guardado para verlo */
    public record Status(String state, List<String> labels, FailureView failure, boolean generated,
        @JsonProperty("has_original") boolean hasOriginal) { }

    /** @return fuente */
    public UUID id() {
      return identity.id();
    }

    /** @return nombre visible */
    public String name() {
      return identity.name();
    }

    /** @return course u own */
    public String origin() {
      return identity.origin();
    }

    /** @return file, link, video, note u other */
    public String kind() {
      return identity.kind();
    }

    /** @return unidad de una fuente del curso, o {@code null} */
    public String unit() {
      return placement.unit();
    }

    /** @return identidad del material en Cursos, o {@code null} */
    public String contentId() {
      return placement.contentId();
    }

    /** @return dirección de un link o video propio, o {@code null} */
    public String url() {
      return placement.url();
    }

    /** @return queued, running, ready o failed */
    public String state() {
      return status.state();
    }

    /** @return etiquetas puestas en la fuente */
    public List<String> labels() {
      return status.labels();
    }

    /** @return por qué falló, o {@code null} */
    public FailureView failure() {
      return status.failure();
    }

    /** @return si es una nota guardada desde un resumen */
    public boolean generated() {
      return status.generated();
    }

    /** @return si el archivo original está guardado */
    public boolean hasOriginal() {
      return status.hasOriginal();
    }

    /** @param source fuente del material del curso
     * @return cómo se ve en el listado: lista siempre y sin etiquetas */
    static SourceView ofCourse(AgentChatSources.Source source) {
      return new SourceView(new Identity(source.id(), source.name(), "course", source.kind()),
          new Placement(source.unit(), source.contentId(), null),
          new Status("ready", List.of(), null, false, false));
    }

    /** @param source fuente propia del alumno
     * @return cómo se ve en el listado */
    static SourceView ofOwn(NotebookSource source) {
      return ofOwn(source, List.of());
    }

    /** @param source fuente propia del alumno
     * @param labels etiquetas asociadas
     * @return cómo se ve en el listado, sin original guardado */
    static SourceView ofOwn(NotebookSource source, List<String> labels) {
      return ofOwn(source, labels, false);
    }

    /** @param source fuente propia del alumno
     * @param labels etiquetas asociadas
     * @param hasOriginal si su archivo original está guardado
     * @return cómo se ve en el listado */
    static SourceView ofOwn(NotebookSource source, List<String> labels, boolean hasOriginal) {
      return ofOwn(source, labels, hasOriginal, null);
    }

    /** @param source fuente propia del alumno
     * @param labels etiquetas asociadas
     * @param hasOriginal si su archivo original está guardado
     * @param pages hojas de un PDF generado listo, o {@code null}
     * @return cómo se ve en el listado, con la descarga si es un PDF listo */
    static SourceView ofOwn(NotebookSource source, List<String> labels, boolean hasOriginal, Integer pages) {
      var failure = source.failure();
      return new SourceView(
          new Identity(source.id(), source.name(), "own", source.kind().name().toLowerCase(Locale.ROOT)),
          new Placement(null, null, ownUrl(source)),
          new Status(source.state().name().toLowerCase(Locale.ROOT), labels != null ? labels : List.of(),
              failure == null ? null : new FailureView(failure.message(), failure.retryable()),
              source.generated(), hasOriginal),
          pages == null ? Download.NONE : new Download(pages, "sources/" + source.id() + "/file"));
    }

    private static String ownUrl(NotebookSource source) {
      return source.kind() == NotebookSourceKind.LINK || source.kind() == NotebookSourceKind.VIDEO
          ? source.sourceUrl() : null;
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
