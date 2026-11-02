package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusCasePatchRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusCaseRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusCategoriesResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusDeleteRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusPageResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusSuggestionsResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusWriteResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper.ModerationCorpusApiMapper;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationCorpusService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CorpusWrite;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreateCorpusCaseCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.UpdateCorpusCaseCommand;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusFilter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusPage;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API admin del corpus de moderación (MOD-H09). Solo el ADMIN que llega por
 * el Back Office, con el scope {@code llm.moderation-corpus.manage}. Solo se
 * escribe en el set de calibración; el golden es de solo lectura. */
@RestController
public class ModerationCorpusAdminController {

  /** Permission and service scope for this operation. */
  private static final String CORPUS_MANAGE = "llm.moderation-corpus.manage";


  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_MODERATION_READ = "llm.moderation.read";

  /** Ruta base bajo el prefijo del Gateway (H01-06). */
  private static final String BASE =
      "${app.api.private-path:/api/llm}/admin/moderation/corpus";

  /** Tamaño máximo de página. */
  private static final int MAX_PAGE_SIZE = 100;

  /** Exige ADMIN y el scope del corpus. */
  private final ModerationCorpusAuthorization authorization;
  /** Casos de uso del corpus. */
  private final ModerationCorpusService service;

  /** @param authorizationParam autorización de la API admin del corpus
   * @param serviceParam casos de uso del corpus */
  public ModerationCorpusAdminController(
      ModerationCorpusAuthorization authorizationParam,
      ModerationCorpusService serviceParam) {
    this.authorization = authorizationParam;
    this.service = serviceParam;
  }

  /** @param dataset CALIBRATION o GOLDEN; sin valor, ambos
   * @param category categoría a listar
   * @param severity LOW, MEDIUM o HIGH
   * @param page número de página, desde 0
   * @param size casos por página, de 1 a 100
   * @return la página y la versión vigente del corpus */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_MODERATION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {CORPUS_MANAGE})
  @GetMapping(BASE + "/cases")
  public ModerationCorpusPageResponse list(
      @RequestParam(required = false) String dataset,
      @RequestParam(required = false) String category,
      @RequestParam(required = false) String severity,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    authorization.requirePermittedManager();
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw ProblemDetailsFactory.invalidFields(
          "page must be >= 0 and size between 1 and 100",
          ProblemDetailsFactory.pagingErrors(page, size, MAX_PAGE_SIZE));
    }
    CorpusPage result = service.list(
        new CorpusFilter(ModerationCorpusApiMapper.dataset(dataset), category,
            ModerationCorpusApiMapper.severity(severity)),
        page, size);
    return new ModerationCorpusPageResponse(
        result.items().stream().map(ModerationCorpusApiMapper::toResponse)
            .toList(),
        page, size, result.total(), service.currentVersion());
  }

  /** Sugerencias del buscador: hasta 10 casos y 10 categorías.
   * @param q texto a buscar, de 2 o más letras o números
   * @return los casos y categorías que contienen lo escrito */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_MODERATION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {CORPUS_MANAGE})
  @GetMapping(BASE + "/suggestions")
  public ModerationCorpusSuggestionsResponse suggestions(
      @RequestParam(required = false) String q) {
    authorization.requirePermittedManager();
    try {
      return ModerationCorpusApiMapper.toSuggestions(service.suggest(q));
    } catch (IllegalArgumentException e) {
      throw ProblemDetailsFactory.invalidFields(
          e.getMessage(),
          List.of(
              ProblemDetailsFactory.validationError(
                  "q", LlmErrorCode.VALIDATION_TOO_SHORT, Map.of("min", 2))),
          e);
    }
  }

  /** Exporta un set del corpus a {@code .jsonl}, con el formato de los
   * archivos que usa el CI.
   * @param dataset CALIBRATION o GOLDEN
   * @return una línea JSON por caso, en orden de referencia */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_MODERATION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {CORPUS_MANAGE})
  @GetMapping(BASE + "/export")
  public ResponseEntity<String> export(
      @RequestParam(required = false) String dataset) {
    authorization.requirePermittedManager();
    CorpusDataset set = ModerationCorpusApiMapper.dataset(dataset);
    if (set == null) {
      throw ProblemDetailsFactory.requiredField(
          "dataset is required: CALIBRATION or GOLDEN", "dataset");
    }
    String file = set.name().toLowerCase(java.util.Locale.ROOT) + ".jsonl";
    return ResponseEntity.ok()
        .contentType(MediaType.parseMediaType("application/x-ndjson"))
        .header(HttpHeaders.CONTENT_DISPOSITION,
            "attachment; filename=\"" + file + "\"")
        .body(ModerationCorpusApiMapper.toJsonl(service.export(set)));
  }

  /** Las 12 categorías con su severidad y cantidad de casos.
   * @return una fila por categoría */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_MODERATION_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {CORPUS_MANAGE})
  @GetMapping(BASE + "/categories")
  public ModerationCorpusCategoriesResponse categories() {
    authorization.requirePermittedManager();
    return ModerationCorpusApiMapper.toCategories(service.categoryCounts());
  }

  /** Agrega un caso al set de calibración.
   * @param request datos del caso y motivo
   * @return 201 con el caso y la versión nueva del corpus */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.moderation.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {CORPUS_MANAGE})
  @PostMapping(BASE + "/cases")
  public ResponseEntity<ModerationCorpusWriteResponse> create(
      @Valid @RequestBody ModerationCorpusCaseRequest request) {
    CallerIdentity caller = authorization.requirePermittedManager();
    CorpusWrite written = service.create(new CreateCorpusCaseCommand(
        request.candidate(),
        ModerationCorpusApiMapper.context(request.context()),
        ModerationCorpusApiMapper.label(request.label()),
        change(request.reason(), caller)));
    return ResponseEntity.status(HttpStatus.CREATED).body(toWrite(written));
  }

  /** Edita un caso; solo cambian los campos enviados.
   * @param caseId caso a editar
   * @param request campos nuevos y motivo
   * @return el caso y la versión nueva del corpus */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.moderation.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {CORPUS_MANAGE})
  @PatchMapping(BASE + "/cases/{caseId}")
  public ModerationCorpusWriteResponse update(@PathVariable UUID caseId,
      @Valid @RequestBody ModerationCorpusCasePatchRequest request) {
    CallerIdentity caller = authorization.requirePermittedManager();
    return toWrite(service.update(new UpdateCorpusCaseCommand(caseId,
        request.candidate(),
        request.context() == null
            ? null : ModerationCorpusApiMapper.context(request.context()),
        ModerationCorpusApiMapper.patch(request.label()),
        change(request.reason(), caller))));
  }

  /** Borra un caso del set de calibración.
   * @param caseId caso a borrar
   * @param request motivo de la baja
   * @return el caso borrado y la versión nueva del corpus */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.moderation.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {CORPUS_MANAGE})
  @DeleteMapping(BASE + "/cases/{caseId}")
  public ModerationCorpusWriteResponse delete(@PathVariable UUID caseId,
      @Valid @RequestBody ModerationCorpusDeleteRequest request) {
    CallerIdentity caller = authorization.requirePermittedManager();
    return toWrite(service.delete(caseId, change(request.reason(), caller)));
  }

  private static ChangeContext change(String reason, CallerIdentity caller) {
    return new ChangeContext(reason, caller.delegatedUserId());
  }

  private static ModerationCorpusWriteResponse toWrite(CorpusWrite written) {
    return new ModerationCorpusWriteResponse(
        ModerationCorpusApiMapper.toResponse(written.corpusCase()),
        written.version());
  }
}
