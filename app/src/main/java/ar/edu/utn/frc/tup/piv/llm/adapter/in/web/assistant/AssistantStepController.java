package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.assistant;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.TutorInteractionController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** {@code /assistant/steps}: endpoint of the levelled assistant for the
 * practical service with the {@code llm.assistant.step} scope. JSON by
 * default; with {@code Accept: text/event-stream} the same step as events.
 * {@code DELETE /{step_id}} cancels a running step. */
@RestController
@RequestMapping("${app.api.private-path}/assistant/steps")
public class AssistantStepController {
  /** JSON key of the step id. */
  static final String STEP_ID = "step_id";
  /** Scope of the caller. */
  static final String SCOPE = "llm.assistant.step";
  /** Catalog permission of the route (the service reaches it by scope). */
  private static final String PERMISSION = "llm.conversation.write";
  /** Time the event stream may stay open, in milliseconds. */
  private static final long EMITTER_TIMEOUT_MS = 330_000L;

  /** service. */
  private final AssistantStepService service;
  /** trusted service. */
  private final String trustedService;

  /** @param serviceParam step use case
   * @param trustedServiceParam service allowed to call this endpoint */
  public AssistantStepController(AssistantStepService serviceParam,
      @Value("${llm.assistant.trusted-service:practical-challenge-service}") String trustedServiceParam) {
    this.service = serviceParam;
    this.trustedService = trustedServiceParam;
  }

  /** @param body request
   * @param idempotencyKey id of the step, made by the client
   * @param acceptLanguage language of fixed notices
   * @return the answer of the step */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = PERMISSION,
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE},
      serviceScopes = {SCOPE})
  @PreAuthorize("hasRole('MS') and hasAuthority('" + SCOPE + "')")
  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
  public AssistantStepDtos.StepResponse step(@RequestBody AssistantStepDtos.StepRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey,
      @RequestHeader(value = "Accept-Language", required = false) String acceptLanguage) {
    var command = body.toCommand(idempotencyKey, TutorInteractionController.normalizeLanguage(acceptLanguage));
    var actor = GatewayIdentitySupport.requireServiceAndScopeForLearner(trustedService, SCOPE,
        command.context().studentId());
    return AssistantStepDtos.StepResponse.from(service.step(command, actor));
  }

  /** Same step as server-sent events. Validation, key and quota come first
   * (HTTP 422, 409, 429); a later failure is an {@code error} event.
   * @param body request
   * @param idempotencyKey id of the step
   * @param acceptLanguage language of fixed notices
   * @return the event stream */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = PERMISSION,
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE},
      serviceScopes = {SCOPE})
  @PreAuthorize("hasRole('MS') and hasAuthority('" + SCOPE + "')")
  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter stream(@RequestBody AssistantStepDtos.StepRequest body,
      @RequestHeader("Idempotency-Key") UUID idempotencyKey,
      @RequestHeader(value = "Accept-Language", required = false) String acceptLanguage) {
    var command = body.toCommand(idempotencyKey, TutorInteractionController.normalizeLanguage(acceptLanguage));
    var actor = GatewayIdentitySupport.requireServiceAndScopeForLearner(trustedService, SCOPE,
        command.context().studentId());
    var admission = service.admit(command, actor);
    var emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
    // A client that goes away stops the provider call like a cancel.
    emitter.onTimeout(() -> service.abandon(admission));
    emitter.onError(failure -> service.abandon(admission));
    emitter.onCompletion(() -> service.abandon(admission));
    SecurityContext security = SecurityContextHolder.getContext();
    var contextual = AiCallScope.propagate(() -> {
      run(admission, emitter);
      return null;
    });
    Thread.ofVirtual().start(() -> {
      SecurityContextHolder.setContext(security);
      try {
        contextual.get();
      } finally {
        SecurityContextHolder.clearContext();
      }
    });
    return emitter;
  }

  /** @param stepId id of the step to cancel
   * @return 204 when a running step was signalled, 404 otherwise */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = PERMISSION,
      legacyRoles = {ADMIN_ROLE, PROFESSOR_ROLE, STUDENT_ROLE},
      serviceScopes = {SCOPE})
  @PreAuthorize("hasRole('MS') and hasAuthority('" + SCOPE + "')")
  @DeleteMapping("/{step_id}")
  public ResponseEntity<Void> cancel(@PathVariable(STEP_ID) String stepId) {
    GatewayIdentitySupport.requireServiceOnly(trustedService, SCOPE);
    return ResponseEntity.status(service.cancel(stepId) ? HttpStatus.NO_CONTENT : HttpStatus.NOT_FOUND).build();
  }

  // The emitter is completed whatever happens, an Error included.
  private void run(AssistantStepService.Admission admission, SseEmitter emitter) {
    var events = new AssistantStepEvents(emitter);
    var live = new LiveEvents(events);
    try {
      var result = service.stream(admission, live);
      String id = result.stepId();
      if (!live.textSent) {
        events.wholeText(id, result.content());
      }
      if (!live.toolSent) {
        result.toolCalls().forEach(call -> events.toolCall(id, call));
      }
      events.finished(result);
    } catch (RuntimeException failure) {
      events.failed(live.stepId, failure);
    } catch (Error fatal) {
      events.failed(live.stepId, fatal);
      throw fatal;
    } finally {
      emitter.complete();
    }
  }

  /** Forwards what the step releases while it runs. */
  private static final class LiveEvents implements AssistantStepService.Events {
    /** events. */
    private final AssistantStepEvents events;
    /** step id. */
    private String stepId;
    /** text sent. */
    private boolean textSent;
    /** tool sent. */
    private boolean toolSent;

    LiveEvents(AssistantStepEvents eventsParam) {
      this.events = eventsParam;
    }

    @Override
    public void started(String id) {
      this.stepId = id;
      events.step(id);
    }

    @Override
    public void textDelta(String text) {
      textSent = true;
      events.text(stepId, text);
    }

    @Override
    public void toolCall(ToolCall call) {
      toolSent = true;
      events.toolCall(stepId, call);
    }
  }
}
