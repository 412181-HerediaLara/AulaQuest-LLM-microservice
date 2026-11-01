package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationCorpusCaseRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationGoldenVersionsResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationGoldenWriteResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper.ModerationCorpusApiMapper;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper.ModerationGoldenApiMapper;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationGoldenService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ChangeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CreateCorpusCaseCommand;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** API admin del golden set versionado (MOD-H12). Mismo acceso que el corpus:
 * ADMIN del Back Office con el scope {@code llm.moderation-corpus.manage}. El
 * golden no se edita ni se borra: solo se agregan casos, y cada alta crea una
 * versión nueva. */
@RestController
public class ModerationGoldenAdminController {

  /** Ruta base bajo el prefijo del Gateway (H01-06). */
  private static final String BASE =
      "${app.api.private-path:/api/llm}/admin/moderation/golden";

  /** Exige ADMIN y el scope del corpus. */
  private final ModerationCorpusAuthorization authorization;
  /** Casos de uso del golden. */
  private final ModerationGoldenService service;

  /** @param authorizationParam autorización de la API admin del corpus
   * @param serviceParam casos de uso del golden */
  public ModerationGoldenAdminController(ModerationCorpusAuthorization authorizationParam,
      ModerationGoldenService serviceParam) {
    this.authorization = authorizationParam;
    this.service = serviceParam;
  }

  /** @return las versiones del golden con su diff, de la más nueva a la más vieja */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.moderation.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {"llm.moderation-corpus.manage"})
  @GetMapping(BASE + "/versions")
  public ModerationGoldenVersionsResponse versions() {
    authorization.requirePermittedManager();
    return ModerationGoldenApiMapper.toVersions(service.versions());
  }

  /** Agrega un caso al golden y crea una versión nueva.
   * @param request datos del caso y motivo
   * @return 201 con el caso, la versión del golden y la del corpus */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.moderation.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {"llm.moderation-corpus.manage"})
  @PostMapping(BASE + "/cases")
  public ResponseEntity<ModerationGoldenWriteResponse> addCase(
      @Valid @RequestBody ModerationCorpusCaseRequest request) {
    CallerIdentity caller = authorization.requirePermittedManager();
    return ResponseEntity.status(HttpStatus.CREATED).body(
        ModerationGoldenApiMapper.toWrite(service.addCase(new CreateCorpusCaseCommand(
            request.candidate(), ModerationCorpusApiMapper.context(request.context()),
            ModerationCorpusApiMapper.label(request.label()),
            new ChangeContext(request.reason(), caller.delegatedUserId())))));
  }
}
