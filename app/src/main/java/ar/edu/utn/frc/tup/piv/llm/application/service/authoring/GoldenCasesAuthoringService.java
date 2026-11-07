package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService.ExternalTemplate;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.ExternalBundleService.ExternalValidation;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenCasesBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricAuthoringOrigin;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Casos de prueba nuevos para una rúbrica publicada, con el mismo
 * funcionamiento que el armado completo pero solo de casos: prompt por defecto
 * con la rúbrica cargada, IA externa validada y propuesta con la IA de la
 * plataforma, que pasa por el mismo AI Gateway y la guarda de IA del curso.
 * Un trabajo activo por persona y curso. */
@Service
@DetailedPromptEnabled
public class GoldenCasesAuthoringService {
  /** Trabajo de la propuesta: el del golden set asistido. */
  private static final AuthoringJobKind KIND = AuthoringJobKind.GOLDEN_SET_PROPOSAL;

  /** Rúbrica publicada del curso o de la plantilla institucional. */
  private final GoldenCasesPackSource packs;
  /** IA externa solo de casos. */
  private final ExternalGoldenCasesService external;
  /** Encolado con idempotencia y guarda de IA del curso. */
  private final EvaluatorAuthoringService authoring;
  /** Trabajos del asistente. */
  private final AuthoringJobStore store;
  /** Límites del armado. */
  private final RubricAuthoringProperties limits;
  /** Lector del resultado guardado. */
  private final AuthoringJson json;

  /** @param packsParam packs de rúbrica
   * @param externalParam IA externa solo de casos
   * @param authoringParam encolado del asistente
   * @param storeParam trabajos del asistente
   * @param limitsParam límites del armado
   * @param mapperParam lector JSON */
  public GoldenCasesAuthoringService(GoldenCasesPackSource packsParam, ExternalGoldenCasesService externalParam,
      EvaluatorAuthoringService authoringParam, AuthoringJobStore storeParam, RubricAuthoringProperties limitsParam,
      ObjectMapper mapperParam) {
    this.packs = packsParam;
    this.external = externalParam;
    this.authoring = authoringParam;
    this.store = storeParam;
    this.limits = limitsParam;
    this.json = new AuthoringJson(mapperParam);
  }

  /** @param courseId curso
   * @param versionId rúbrica publicada
   * @param caseCount casos a pedir, o {@code null} para el configurado
   * @return el prompt por defecto, con la rúbrica cargada */
  public Preview promptPreview(UUID courseId, UUID versionId, Integer caseCount) {
    var pack = packs.published(courseId, versionId);
    int cases = caseCount(caseCount);
    return new Preview(checked(() -> GoldenCasesPromptBuilder.build(pack.dimensions(), cases)),
        GoldenCasesPromptBuilder.TEMPLATE_VERSION, cases);
  }

  /** @param courseId curso
   * @param versionId rúbrica publicada
   * @param userPrompt user prompt aceptado
   * @param caseCount casos a pedir, o {@code null} para el configurado
   * @return instrucciones y plantilla JSON solo de casos */
  public ExternalTemplate externalTemplate(UUID courseId, UUID versionId, String userPrompt, Integer caseCount) {
    var pack = packs.published(courseId, versionId);
    int cases = caseCount(caseCount);
    return checked(() -> external.template(pack.keys(), userPrompt, cases));
  }

  /** @param courseId curso
   * @param versionId rúbrica publicada
   * @param pastedText lo que devolvió la IA externa
   * @return si es válido, sus errores con ruta y los casos normalizados */
  public ExternalValidation externalValidation(UUID courseId, UUID versionId, String pastedText) {
    return external.validate(pastedText, packs.published(courseId, versionId).keys());
  }

  /** Encola la propuesta con la IA de la plataforma: la guarda de IA del curso
   * se aplica al encolar y cada llamada descuenta por el AI Gateway.
   * @param request curso, rúbrica, prompt, enunciado, casos y clave
   * @param actor docente
   * @return el trabajo encolado */
  @Transactional
  public AuthoringJob requestProposal(ProposalRequest request, CallerIdentity actor) {
    var pack = packs.published(request.courseId(), request.versionId());
    String prompt = checked(() -> UserPromptBuilder.accepted(request.userPrompt()));
    requireEnoughText(prompt);
    var input = proposalInput(pack, prompt, request);
    var owner = new AuthoringJob.Owner(request.courseId(), actor.delegatedUserId());
    store.lockOwner(owner);
    if (request.idempotencyKey() == null || !store.existsByKey(owner, KIND, request.idempotencyKey())) {
      requireIdle(owner);
    }
    return authoring.submit(new EvaluatorAuthoringService.Submission(request.courseId(), KIND, input,
        request.idempotencyKey()), actor);
  }

  /** @param courseId curso
   * @param versionId rúbrica publicada
   * @param proposalId trabajo
   * @param actor docente
   * @return la propuesta, solo si es de esa persona; con los casos al terminar */
  public Optional<Proposal> findProposal(UUID courseId, UUID versionId, UUID proposalId, CallerIdentity actor) {
    List<String> keys = packs.published(courseId, versionId).keys();
    return authoring.find(courseId, KIND, proposalId)
        .filter(job -> job.owner().requestedBy() != null && job.owner().requestedBy().equals(actor.delegatedUserId()))
        .filter(job -> boundTo(job, versionId))
        .map(job -> new Proposal(job, bundleOf(job), keys));
  }

  /** @param courseId curso o alcance de plataforma
   * @param key clave del pedido, o {@code null}
   * @param actor quien pide
   * @return si esa clave ya dejó una propuesta de esta persona: repetirla no gasta */
  @Transactional(readOnly = true)
  public boolean isReplay(UUID courseId, UUID key, CallerIdentity actor) {
    return key != null && store.existsByKey(new AuthoringJob.Owner(courseId, actor.delegatedUserId()), KIND, key);
  }

  // Un pedido se ve solo bajo su rúbrica: la entrada vive mientras corre y
  // el resultado al terminar; cerrado sin resultado no muestra casos.
  private boolean boundTo(AuthoringJob job, UUID versionId) {
    String stored = job.payload().input() != null ? job.payload().input() : job.payload().result();
    return stored == null || versionId.equals(json.read(stored, Origin.class).rubricVersionId());
  }

  private GoldenCasesBundle bundleOf(AuthoringJob job) {
    String stored = job.payload().result();
    if (job.status() != AuthoringJobStatus.COMPLETED || stored == null) {
      return null;
    }
    var result = json.read(stored, GoldenSetProposalResult.class);
    return new GoldenCasesBundle(result.cases(), new RubricBundle.Provenance(RubricAuthoringOrigin.AI_ASSISTED,
        result.provenance().generatorVersion(), result.provenance().modelId()));
  }

  private GoldenSetProposalInput proposalInput(GoldenCasesPack pack, String prompt, ProposalRequest request) {
    String statement = request.challengeStatement() == null || request.challengeStatement().isBlank() ? prompt
        : request.challengeStatement();
    int cases = caseCount(request.caseCount());
    return checked(() -> new GoldenSetProposalInput(prompt, statement, null, pack.specs(), cases, pack.id()));
  }

  private int caseCount(Integer requested) {
    return checked(() -> UserPromptBuilder.requireCaseCount(requested == null ? limits.getDefaultCaseCount()
        : requested));
  }

  private void requireEnoughText(String prompt) {
    if (prompt.strip().length() < limits.getMinPromptChars()) {
      throw CatalogCodes.unprocessable(new IllegalArgumentException(
          "user_prompt must have at least " + limits.getMinPromptChars() + " characters"));
    }
  }

  private void requireIdle(AuthoringJob.Owner owner) {
    if (store.hasActive(owner, KIND)) {
      throw new CodedException(CatalogCodes.AUTHORING_JOB_ACTIVE,
          "Ya tenés un pedido en curso; consultalo antes de pedir otro");
    }
  }

  // Una entrada fuera de las reglas es un 422 del docente, no un error nuestro.
  private static <T> T checked(java.util.function.Supplier<T> action) {
    try {
      return action.get();
    } catch (IllegalArgumentException invalid) {
      throw CatalogCodes.unprocessable(invalid);
    }
  }

  /** @param rubricVersionId rúbrica publicada de origen del pedido */
  @JsonIgnoreProperties(ignoreUnknown = true)
  private record Origin(UUID rubricVersionId) { }

  /** @param userPrompt texto para aceptar, editar o rechazar
   * @param templateVersion versión de la plantilla
   * @param caseCount casos pedidos */
  public record Preview(String userPrompt, String templateVersion, int caseCount) { }

  /** @param courseId curso
   * @param versionId rúbrica publicada
   * @param userPrompt user prompt aceptado
   * @param challengeStatement enunciado del desafío, optativo (sin él, el prompt)
   * @param caseCount casos a proponer, o {@code null} para el configurado
   * @param idempotencyKey clave del pedido, o {@code null} */
  public record ProposalRequest(UUID courseId, UUID versionId, String userPrompt, String challengeStatement,
      Integer caseCount, UUID idempotencyKey) { }

  /** @param job trabajo de la propuesta
   * @param bundle casos propuestos, o {@code null} hasta que termina
   * @param keys claves de la rúbrica, para escribirlos en orden */
  public record Proposal(AuthoringJob job, GoldenCasesBundle bundle, List<String> keys) { }
}
