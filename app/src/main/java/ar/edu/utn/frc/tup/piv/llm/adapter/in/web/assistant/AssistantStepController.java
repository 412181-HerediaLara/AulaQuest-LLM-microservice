package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.assistant;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.STUDENT_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.TutorInteractionController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.io.IOException;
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

/** {@code /assistant/steps}: machine-to-machine endpoint of the levelled assistant. Only the practical service,
 * with the {@code llm.assistant.step} scope, reaches it; the organization comes from the gateway like every
 * other route. JSON by default; with {@code Accept: text/event-stream} the same step is delivered as events
 * {@code text_delta}, {@code tool_call}, {@code usage} and {@code end}. {@code DELETE /{step_id}} cancels it. */
@SuppressWarnings("PMD.CommentSize")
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
  /** Characters sent in one {@code text_delta}. */
  private static final int DELTA_CHARS = 80;

  /** service. */
  private final AssistantStepService service;
  /** organizations. */
  private final OrganizationScopeContext organizations;
  /** trusted service. */
  private final String trustedService;

  /** @param serviceParam step use case
   * @param organizationsParam organization of the caller
   * @param trustedServiceParam service allowed to call this endpoint */
  public AssistantStepController(AssistantStepService serviceParam, OrganizationScopeContext organizationsParam,
      @Value("${llm.assistant.trusted-service:practical-challenge-service}") String trustedServiceParam) {
    this.service = serviceParam;
    this.organizations = organizationsParam;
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

  /** Same step delivered as server-sent events. The answer is filtered as a whole before any text is sent:
   * the leak guard needs complete code blocks, so deltas are cut from the filtered answer.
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
    var emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
    UUID organization = organizations.organizationId().orElse(null);
    SecurityContext security = SecurityContextHolder.getContext();
    var contextual = AiCallScope.propagate(() -> {
      run(command, actor, emitter);
      return null;
    });
    Thread.ofVirtual().start(() -> {
      SecurityContextHolder.setContext(security);
      try (var ignored = organization == null ? null : organizations.bindOrganization(organization)) {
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

  private void run(AssistantStepService.Command command, ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity actor,
      SseEmitter emitter) {
    var live = new LiveEvents(emitter);
    try {
      var result = service.stream(command, actor, live);
      String id = result.stepId();
      if (!live.textSent) {
        sendText(emitter, id, result.content());
      }
      if (!live.toolSent) {
        for (var call : result.toolCalls()) {
          sendToolCall(emitter, id, call);
        }
      }
      var usage = result.usage();
      send(emitter, "usage", java.util.Map.of(STEP_ID, id, "prompt_tokens", usage.promptTokens(),
          "completion_tokens", usage.completionTokens()));
      send(emitter, "end", java.util.Map.of(STEP_ID, id, "finish_reason", result.finishReason(),
          "code_fragments", result.codeFragments().stream().map(AssistantStepDtos.Fragment::of).toList()));
      emitter.complete();
    } catch (RuntimeException failure) {
      send(emitter, "error", java.util.Map.of("error", failure.getClass().getSimpleName()));
      emitter.complete();
    }
  }

  /** Forwards what the step releases while it runs. */
  private static final class LiveEvents implements AssistantStepService.Events {
    /** emitter. */
    private final SseEmitter emitter;
    /** step id. */
    private String stepId;
    /** text sent. */
    private boolean textSent;
    /** tool sent. */
    private boolean toolSent;

    LiveEvents(SseEmitter emitterParam) {
      this.emitter = emitterParam;
    }

    @Override
    public void started(String id) {
      this.stepId = id;
      send(emitter, "step", java.util.Map.of(STEP_ID, id));
    }

    @Override
    public void textDelta(String text) {
      textSent = true;
      send(emitter, "text_delta", java.util.Map.of(STEP_ID, stepId, "text", text));
    }

    @Override
    public void toolCall(ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall call) {
      toolSent = true;
      sendToolCall(emitter, stepId, call);
    }
  }

  private static void sendText(SseEmitter emitter, String id, String content) {
    for (int from = 0; from < content.length(); from += DELTA_CHARS) {
      send(emitter, "text_delta", java.util.Map.of(STEP_ID, id,
          "text", content.substring(from, Math.min(content.length(), from + DELTA_CHARS))));
    }
  }

  private static void sendToolCall(SseEmitter emitter, String id,
      ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall call) {
    send(emitter, "tool_call", java.util.Map.of(STEP_ID, id, "tool_call", AssistantStepDtos.Call.of(call),
        "allowed", true));
  }

  private static void send(SseEmitter emitter, String event, Object data) {
    try {
      emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
    } catch (IOException | IllegalStateException ignored) {
      // The client went away: the step still finishes and is recorded; nothing else to deliver.
    }
  }
}
