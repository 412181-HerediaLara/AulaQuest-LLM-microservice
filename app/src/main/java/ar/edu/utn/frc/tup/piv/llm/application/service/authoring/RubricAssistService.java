package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.DimensionDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricPreflightResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Modo A: encola la validación previa y, solo con una suficiente y vigente
 * del mismo pedido, la propuesta. Un trabajo activo por persona, curso y tipo;
 * cada persona ve solo los suyos. Chequear y encolar van bajo un mismo lock. */
@Service
@DetailedPromptEnabled
public class RubricAssistService {
  /** Encolado con idempotencia y guarda de IA del curso. */
  private final EvaluatorAuthoringService authoring;
  /** Trabajos del asistente. */
  private final AuthoringJobStore store;
  /** Bloqueo y límites. */
  private final AuthoringLockService locks;
  /** Lector JSON. */
  private final AuthoringJson json;
  /** Reloj de la vigencia. */
  private final Clock clock;

  /** @param authoringParam encolado del asistente
   * @param storeParam trabajos del asistente
   * @param locksParam bloqueo y límites
   * @param mapperParam lector JSON */
  @Autowired
  public RubricAssistService(EvaluatorAuthoringService authoringParam, AuthoringJobStore storeParam,
      AuthoringLockService locksParam, ObjectMapper mapperParam) {
    this(authoringParam, storeParam, locksParam, mapperParam, Clock.systemUTC());
  }

  /** @param authoringParam encolado del asistente
   * @param storeParam trabajos del asistente
   * @param locksParam bloqueo y límites
   * @param mapperParam lector JSON
   * @param clockParam reloj */
  RubricAssistService(EvaluatorAuthoringService authoringParam, AuthoringJobStore storeParam,
      AuthoringLockService locksParam, ObjectMapper mapperParam, Clock clockParam) {
    this.authoring = authoringParam;
    this.store = storeParam;
    this.locks = locksParam;
    this.json = new AuthoringJson(mapperParam);
    this.clock = clockParam;
  }

  /** Chequeo local sin tokens y, si pasa, la llamada corta.
   * @param request curso, pedido y clave
   * @param actor docente
   * @return el trabajo encolado */
  @Transactional
  public AuthoringJob requestPreflight(Request request, CallerIdentity actor) {
    var owner = new AuthoringJob.Owner(request.courseId(), actor.delegatedUserId());
    store.lockOwner(owner);
    locks.requireUnblocked(owner);
    requireEnoughText(request.input());
    if (request.idempotencyKey() == null
        || !store.existsByKey(owner, AuthoringJobKind.RUBRIC_PREFLIGHT, request.idempotencyKey())) {
      requireIdle(owner, AuthoringJobKind.RUBRIC_PREFLIGHT);
    }
    return authoring.submit(new EvaluatorAuthoringService.Submission(request.courseId(),
        AuthoringJobKind.RUBRIC_PREFLIGHT, request.input(), request.idempotencyKey()), actor);
  }

  /** @param request curso, pedido y clave
   * @param preflightId validación previa suficiente del mismo pedido
   * @param actor docente
   * @return el trabajo encolado */
  @Transactional
  public AuthoringJob requestProposal(Request request, UUID preflightId, CallerIdentity actor) {
    var owner = new AuthoringJob.Owner(request.courseId(), actor.delegatedUserId());
    store.lockOwner(owner);
    locks.requireUnblocked(owner);
    var latest = store.recentCompleted(owner, AuthoringJobKind.RUBRIC_PREFLIGHT, 1).stream().findFirst()
        .filter(f -> f.job().id().equals(preflightId))
        .filter(f -> f.finishedAt().plus(Duration.ofMinutes(locks.properties().getPreflightTtlMinutes()))
            .isAfter(clock.instant()))
        .map(f -> json.read(f.job().payload().result(), RubricPreflightResult.class))
        .filter(r -> r.sufficient() && r.fingerprint().equals(RubricAuthoringData.fingerprint(request.input(), json)));
    if (latest.isEmpty()) {
      throw new CodedException(CatalogCodes.AUTHORING_PREFLIGHT_REQUIRED,
          "La propuesta necesita la última validación previa suficiente y vigente del mismo pedido");
    }
    if (request.idempotencyKey() == null
        || !store.existsByKey(owner, AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, request.idempotencyKey())) {
      requireIdle(owner, AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL);
    }
    return authoring.submit(new EvaluatorAuthoringService.Submission(request.courseId(),
        AuthoringJobKind.RUBRIC_BUNDLE_PROPOSAL, request.input(), request.idempotencyKey()), actor);
  }

  /** @param courseId curso
   * @param kind validación previa o propuesta
   * @param key clave del pedido, o {@code null}
   * @param actor docente
   * @return si esa clave ya dejó un trabajo de este docente */
  @Transactional(readOnly = true)
  public boolean isReplay(UUID courseId, AuthoringJobKind kind, UUID key, CallerIdentity actor) {
    return key != null && store.existsByKey(new AuthoringJob.Owner(courseId, actor.delegatedUserId()), kind, key);
  }

  /** @param courseId curso
   * @param kind validación previa o propuesta
   * @param id trabajo
   * @param actor docente
   * @return el trabajo, solo si es de esa persona */
  public Optional<AuthoringJob> find(UUID courseId, AuthoringJobKind kind, UUID id, CallerIdentity actor) {
    return authoring.find(courseId, kind, id)
        .filter(job -> job.owner().requestedBy() != null && job.owner().requestedBy().equals(actor.delegatedUserId()));
  }

  /** @param courseId curso
   * @param actor docente
   * @return su bloqueo en ese curso */
  public AuthoringLockService.LockStatus lock(UUID courseId, CallerIdentity actor) {
    return locks.status(new AuthoringJob.Owner(courseId, actor.delegatedUserId()));
  }

  /** @return casos de golden set por defecto */
  public int defaultCaseCount() {
    return locks.properties().getDefaultCaseCount();
  }

  private void requireEnoughText(RubricAuthoringInput input) {
    var properties = locks.properties();
    if (input.userPrompt().strip().length() < properties.getMinPromptChars()) {
      throw CatalogCodes.unprocessable(new IllegalArgumentException(
          "user_prompt must have at least " + properties.getMinPromptChars() + " characters"));
    }
    var thin = input.dimensions().stream()
        .filter(d -> d.description().strip().length() < properties.getMinDescriptionChars())
        .map(DimensionDraft::key).findFirst();
    if (thin.isPresent()) {
      throw CatalogCodes.unprocessable(new IllegalArgumentException("description of " + thin.get()
          + " must have at least " + properties.getMinDescriptionChars() + " characters"));
    }
  }

  private void requireIdle(AuthoringJob.Owner owner, AuthoringJobKind kind) {
    if (store.hasActive(owner, kind)) {
      throw new CodedException(CatalogCodes.AUTHORING_JOB_ACTIVE,
          "Ya tenés un pedido en curso; consultalo antes de pedir otro");
    }
  }

  /** @param courseId curso
   * @param input pedido del modo A, ya validado
   * @param idempotencyKey clave del pedido, o {@code null} */
  public record Request(UUID courseId, RubricAuthoringInput input, UUID idempotencyKey) { }
}
