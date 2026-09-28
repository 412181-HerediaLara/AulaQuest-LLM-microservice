package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.PublishPresetRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetCloneService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationPresetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetPage;
import jakarta.validation.Valid;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Community evaluation preset catalog endpoints. */
@RestController
@RequestMapping("/api/llm/evaluation-presets")
@SuppressWarnings("PMD.LooseCoupling")
public class EvaluationPresetController {

  /** Service for evaluation preset CRUD and publishing. */
  private final EvaluationPresetService service;
  /** Service for deep cloning presets to target courses. */
  private final EvaluationPresetCloneService cloneService;
  /** Authorization for golden set operations. */
  private final GoldenSetAuthorization authorization;
  /** Authorization for course-scoped teacher operations. */
  private final CourseAuthorization courseAuthorization;

  /**
   * Creates a new evaluation preset controller.
   * @param serviceParam evaluation preset service
   * @param cloneParam evaluation preset clone service
   * @param authParam golden set authorization
   * @param courseAuthParam course authorization
   */
  public EvaluationPresetController(EvaluationPresetService serviceParam,
      EvaluationPresetCloneService cloneParam,
      GoldenSetAuthorization authParam,
      CourseAuthorization courseAuthParam) {
    this.service = serviceParam;
    this.cloneService = cloneParam;
    this.authorization = authParam;
    this.courseAuthorization = courseAuthParam;
  }

  /**
   * Lists evaluation presets visible to the caller.
   * @param q optional search query
   * @param page page number
   * @param size page size
   * @param headers HTTP headers for authorization
   * @return paginated list of presets
   */
  @GetMapping
  public PresetPage list(
      @RequestParam(required = false) String q,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestHeader org.springframework.http.HttpHeaders headers) {
    CallerIdentity actor = authorization.require();
    return service.findAvailable(actor, q, page, size);
  }

  /**
   * Gets an evaluation preset by ID.
   * @param id preset ID
   * @param headers HTTP headers for authorization
   * @return preset detail
   */
  @GetMapping("/{id}")
  public PresetDetail get(@PathVariable UUID id, @RequestHeader org.springframework.http.HttpHeaders headers) {
    CallerIdentity actor = authorization.require();
    return service.findById(id, actor);
  }

  /**
   * Publishes a new evaluation preset.
   * @param request publish request
   * @param idempotencyKey idempotency key
   * @param headers HTTP headers for authorization
   * @return created preset detail
   */
  @PostMapping
  public ResponseEntity<PresetDetail> publish(
      @Valid @RequestBody PublishPresetRequest request,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey,
      @RequestHeader org.springframework.http.HttpHeaders headers) {
    CallerIdentity actor = authorization.require();
    EvaluationPresetService.PublishPresetCommand command = new EvaluationPresetService.PublishPresetCommand(
        request.name(), request.description(), request.visibility(),
        request.rubricVersionId(), request.goldenSetVersionId());
    PresetDetail created = service.publish(command, actor, idempotencyKey);
    return ResponseEntity
        .created(URI.create("/api/llm/evaluation-presets/" + created.id()))
        .body(created);
  }

  /**
   * Clones an evaluation preset to a target course.
   * @param id preset ID
   * @param courseId target course ID
   * @param idempotencyKey idempotency key
   * @param headers HTTP headers for authorization
   * @return cloned rubric version
   */
  @PostMapping("/{id}/clone-to-course/{courseId}")
  public ResponseEntity<RubricDraftService.RubricVersion> cloneToCourse(
      @PathVariable UUID id,
      @PathVariable UUID courseId,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey,
      @RequestHeader org.springframework.http.HttpHeaders headers) {
    CallerIdentity actor = authorization.require();
    courseAuthorization.requireTeacher(courseId, actor);
    RubricDraftService.RubricVersion created = cloneService.clonePresetToCourse(
        id, courseId, actor, idempotencyKey, hash(id, courseId));
    return ResponseEntity
        .created(URI.create("/api/llm/evaluation-presets/" + id + "/clone-to-course/" + courseId + "/" + created.id()))
        .body(created);
  }

  private String hash(UUID presetId, UUID courseId) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      String payload = presetId + "|" + courseId;
      return HexFormat.of().formatHex(digest.digest(payload.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }
}
