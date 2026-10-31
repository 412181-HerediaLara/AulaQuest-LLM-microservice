package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GeneratorGatewayAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationJobsEnabled;
import ar.edu.utn.frc.tup.piv.llm.application.service.generator.GenerationRequestService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.ChoiceConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.Difficulty;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DocumentRange;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationKind;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationSpec;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.TypeDistribution;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * EP-11·H01: el docente pide la generación de una evaluación y consulta su
 * estado. Solo docentes del curso-cohorte, que pide y consulta sus propios
 * pedidos. El pedido solo se encola: la generación la hace el trabajo.
 */
@RestController
@GenerationJobsEnabled
@RequestMapping("${app.api.private-path}/v1/courses/{courseCohortId}/generation-requests")
public class GenerationRequestController {
  /** Casos de uso del pedido de generación. */
  private final GenerationRequestService service;
  /** Resuelve la identidad autenticada a partir de los headers del Gateway. */
  private final GeneratorGatewayAuthorization authorization;
  /** Verifica que el actor sea docente del curso-cohorte. */
  private final CourseAuthorization courses;
  /** Prefijo de las rutas privadas, para armar el {@code Location}. */
  private final String privatePath;
  /** Guarda que verifica si el curso tiene IA habilitada. */
  private final CourseAiGuard guard;

  /**
   * Crea el controller con guarda permisiva por defecto.
   *
   * @param serviceParam casos de uso del pedido de generación
   * @param authorizationParam resolución de identidad desde los headers
   * @param coursesParam verificación de rol docente sobre el curso-cohorte
   * @param privatePathParam prefijo de las rutas privadas
   */
  public GenerationRequestController(
      GenerationRequestService serviceParam,
      GeneratorGatewayAuthorization authorizationParam,
      CourseAuthorization coursesParam,
      @Value("${app.api.private-path}") String privatePathParam) {
    this(
        serviceParam,
        authorizationParam,
        coursesParam,
        privatePathParam,
        new CourseAiGuard(id -> CourseAiMode.AI_ENABLED));
  }

  /** @param serviceParam casos de uso del pedido de generación
   * @param authorizationParam resolución de identidad desde los headers
   * @param coursesParam verificación de rol docente sobre el curso-cohorte
   * @param privatePathParam prefijo de las rutas privadas
   * @param guardParam guarda que verifica el modo de IA del curso */
  @Autowired
  public GenerationRequestController(
      GenerationRequestService serviceParam,
      GeneratorGatewayAuthorization authorizationParam,
      CourseAuthorization coursesParam,
      @Value("${app.api.private-path}") String privatePathParam,
      CourseAiGuard guardParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
    this.courses = coursesParam;
    this.privatePath = privatePathParam;
    this.guard = guardParam;
  }

  /**
   * Pide una generación.
   *
   * @param courseCohortId curso-cohorte del pedido
   * @param body datos del pedido
   * @param key clave de idempotencia del pedido
   * @return 202 con el pedido, o 200 si es un pedido repetido
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.generation.write",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE},
      serviceScopes = {"llm.generator.manage"})
  @PostMapping
  public ResponseEntity<Status> create(
      @PathVariable UUID courseCohortId,
      @RequestBody Body body,
      @RequestHeader("Idempotency-Key") UUID key) {
    CallerIdentity actor = authorize(courseCohortId);
    guard.requireAi(courseCohortId, AiCallDomain.GENERATOR);
    var accepted = service.request(courseCohortId, body.toCommand(), key, actor);
    Status status = Status.of(accepted.request());
    if (!accepted.created()) {
      return ResponseEntity.ok(status);
    }
    URI location = URI.create(privatePath + "/v1/courses/" + courseCohortId + "/generation-requests/" + status.id());
    return ResponseEntity.status(HttpStatus.ACCEPTED).location(location).body(status);
  }

  /**
   * Estado de un pedido del docente.
   *
   * @param courseCohortId curso-cohorte del pedido
   * @param id pedido
   * @return el estado del pedido
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.generation.read",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE},
      serviceScopes = {"llm.generator.manage"})
  @GetMapping("/{id}")
  public Status get(@PathVariable UUID courseCohortId, @PathVariable UUID id) {
    CallerIdentity actor = authorize(courseCohortId);
    return Status.of(service.get(courseCohortId, id, actor));
  }

  /**
   * Pedidos del docente en el curso-cohorte.
   *
   * @param courseCohortId curso-cohorte
   * @return sus pedidos, el más nuevo primero
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.generation.read",
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE},
      serviceScopes = {"llm.generator.manage"})
  @GetMapping
  public Page list(@PathVariable UUID courseCohortId) {
    CallerIdentity actor = authorize(courseCohortId);
    List<GenerationRequest> requests = service.list(courseCohortId, actor);
    Map<UUID, DraftSummary> drafts = service.draftSummaries(courseCohortId, requests);
    return new Page(
        requests.stream()
            .map(request -> Status.of(request, drafts.get(request.id())))
            .toList());
  }

  private CallerIdentity authorize(UUID courseCohortId) {
    CallerIdentity actor = authorization.require();
    courses.requireGenerationTeacher(courseCohortId, actor);
    return actor;
  }

  // Cuerpo del pedido en snake_case (ver 05-pedido-de-generacion.md).
  public record Body(
      GenerationKind kind,
      @JsonProperty("total_questions") Integer totalQuestions,
      @JsonProperty("type_percent")
          @JsonDeserialize(using = TypePercentDeserializer.class)
          Map<QuestionType, Integer> typePercent,
      @JsonProperty("difficulty_percent")
          @JsonDeserialize(using = DifficultyPercentDeserializer.class)
          Map<Difficulty, Integer> difficultyPercent,
      List<DocumentItem> documents,
      @JsonProperty("focus_topic") String focusTopic,
      String instructions,
      List<DistributionItem> distribution) {

    GenerationRequestService.Command toCommand() {
      List<DocumentRange> ranges =
          documents == null ? null : documents.stream().map(DocumentItem::toRange).toList();
      return new GenerationRequestService.Command(
          kind,
          totalQuestions,
          typePercent,
          difficultyPercent,
          ranges,
          focusTopic,
          instructions,
          distribution == null
              ? List.of()
              : distribution.stream().map(DistributionItem::toDomain).toList());
    }
  }

  // Cantidades exactas de un tipo. Con esto, los porcentajes del pedido se ignoran.
  public record DistributionItem(
      QuestionType type,
      int easy,
      int medium,
      int hard,
      @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ChoiceItem> choices) {

    static DistributionItem of(TypeDistribution row) {
      return new DistributionItem(
          row.type(),
          row.easy(),
          row.medium(),
          row.hard(),
          row.choices().stream().map(ChoiceItem::of).toList());
    }

    // Un elemento nulo pasa sin tipo para que lo rechace el validador.
    static TypeDistribution toDomain(DistributionItem item) {
      return item == null
          ? new TypeDistribution(null, 0, 0, 0)
          : new TypeDistribution(
              item.type,
              item.easy,
              item.medium,
              item.hard,
              item.choices == null
                  ? List.of()
                  : item.choices.stream().map(ChoiceItem::toDomain).toList());
    }
  }

  // Forma de una pregunta de opción múltiple.
  public record ChoiceItem(int options, int correct) {

    static ChoiceItem of(ChoiceConfig choice) {
      return new ChoiceItem(choice.options(), choice.correct());
    }

    // Un elemento nulo pasa sin opciones para que lo rechace el validador.
    static ChoiceConfig toDomain(ChoiceItem item) {
      return item == null
          ? new ChoiceConfig(0, 0)
          : new ChoiceConfig(item.options, item.correct);
    }
  }

  // Documento del pedido, con claves snake_case; el rango ausente no se envía.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record DocumentItem(
      @JsonProperty("document_id") UUID documentId,
      @JsonProperty("page_from") Integer pageFrom,
      @JsonProperty("page_to") Integer pageTo) {

    static DocumentItem of(DocumentRange range) {
      return new DocumentItem(range.documentId(), range.pageFrom(), range.pageTo());
    }

    // Un elemento nulo pasa sin id para que lo rechace el validador.
    static DocumentRange toRange(DocumentItem item) {
      return item == null
          ? new DocumentRange(null, null, null)
          : new DocumentRange(item.documentId, item.pageFrom, item.pageTo);
    }
  }

  // Estado del pedido en snake_case; los parámetros permiten reintentarlo
  // igual.
  public record Status(
      UUID id,
      GenerationKind kind,
      String status,
      @JsonProperty("total_questions") int totalQuestions,
      @JsonProperty("created_at") Instant createdAt,
      @JsonProperty("started_at") Instant startedAt,
      @JsonProperty("finished_at") Instant finishedAt,
      int attempts,
      @JsonProperty("failure_code") String failureCode,
      @JsonProperty("failure_detail") String failureDetail,
      Parameters parameters,
      @JsonInclude(JsonInclude.Include.NON_NULL) DraftBrief draft) {

    static Status of(GenerationRequest request) {
      return of(request, null);
    }

    static Status of(GenerationRequest request, DraftSummary draft) {
      var state = request.state();
      var failure = state.failure();
      return new Status(
          request.id(),
          request.spec().kind(),
          state.status().name(),
          request.spec().plan().total(),
          state.createdAt(),
          state.startedAt(),
          state.finishedAt(),
          state.attempts(),
          failure == null ? null : failure.code(),
          failure == null ? null : failure.detail(),
          Parameters.of(request.spec()),
          draft == null ? null : DraftBrief.of(draft));
    }
  }

  // Última versión del borrador, solo en el listado: sin las preguntas.
  public record DraftBrief(int version, DraftStatus status, Counts counts) {

    static DraftBrief of(DraftSummary draft) {
      return new DraftBrief(
          draft.version(),
          draft.status(),
          new Counts(draft.pending(), draft.approved(), draft.discarded()));
    }
  }

  // Conteos por estado de revisión.
  public record Counts(int pending, int approved, int discarded) { }

  // Parámetros para reintentar el pedido igual, en el formato del alta.
  // Sin kind ni total_questions; lo opcional ausente no se envía.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Parameters(
      @JsonProperty("type_percent") Map<String, Integer> typePercent,
      @JsonProperty("difficulty_percent") Map<String, Integer> difficultyPercent,
      List<DocumentItem> documents,
      @JsonProperty("focus_topic") String focusTopic,
      String instructions,
      List<DistributionItem> distribution) {

    static Parameters of(GenerationSpec spec) {
      return new Parameters(
          snakeCaseKeys(spec.plan().typePercent()),
          snakeCaseKeys(spec.plan().difficultyPercent()),
          spec.scope().documents().stream().map(DocumentItem::of).toList(),
          spec.scope().focusTopic(),
          spec.instructions(),
          spec.plan().distribution().isEmpty()
              ? null
              : spec.plan().distribution().stream().map(DistributionItem::of).toList());
    }

    // Claves en minúscula y en el orden del enum, como las acepta el alta.
    private static <E extends Enum<E>> Map<String, Integer> snakeCaseKeys(Map<E, Integer> percents) {
      Map<String, Integer> result = new LinkedHashMap<>();
      new TreeMap<>(percents)
          .forEach((key, value) -> result.put(key.name().toLowerCase(Locale.ROOT), value));
      return result;
    }
  }

  /**
   * Lista de pedidos.
   *
   * @param items pedidos, el más nuevo primero
   */
  public record Page(List<Status> items) { }
}
