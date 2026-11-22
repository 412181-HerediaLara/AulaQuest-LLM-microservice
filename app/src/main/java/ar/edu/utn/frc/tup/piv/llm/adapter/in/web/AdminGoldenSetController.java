package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.CourseGoldenSetVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.CourseGoldenSetViewResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetCaseInputRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetCaseSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetDetailResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetPublicationResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.PlatformGoldenSetService;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Golden set institucional (2026-10-24): el admin arma, publica y versiona
 * el golden set de plataforma que calibra el perfil institucional y que los
 * cursos copian como base. Solo ADMIN o el gestor institucional. */
@RestController
@RequestMapping("${app.api.private-path}/admin/golden-sets")
public class AdminGoldenSetController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.institutional-calibration.manage";


  /** Authorization code of these routes. */
  private static final String AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE = "llm.golden-set.write";
  /** Prefijo de las URIs {@code Location}. */
  private static final String LOCATION = "/api/llm/admin/golden-sets/";
  /** Golden sets de alcance plataforma. */
  private final PlatformGoldenSetService service;
  /** ADMIN o gestor institucional. */
  private final GoldenSetAuthorization authorization;

  /** @param serviceParam golden sets de alcance plataforma
   * @param authorizationParam ADMIN o gestor institucional */
  public AdminGoldenSetController(PlatformGoldenSetService serviceParam,
      GoldenSetAuthorization authorizationParam) {
    this.service = serviceParam;
    this.authorization = authorizationParam;
  }

  /** @return las versiones institucionales con sus casos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.golden-set.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public Page list() {
    authorization.requireHumanAdminOrInstitutionalManager();
    return new Page(service.list().stream().map(CourseGoldenSetViewResponse::from).toList());
  }

  /** @param request nombre del golden set
   * @return 201 con el borrador nuevo */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping
  public ResponseEntity<CourseGoldenSetVersionResponse> create(@RequestBody CreateDraft request) {
    var actor = authorization.requireHumanAdminOrInstitutionalManager();
    var created = service.createDraft(request.name(), actor);
    return ResponseEntity.created(URI.create(LOCATION + created.id()))
        .body(CourseGoldenSetVersionResponse.from(created));
  }

  /** @param versionId versión institucional
   * @return la versión con el detalle de sus casos */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.golden-set.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{versionId}")
  public GoldenSetDetailResponse get(@PathVariable UUID versionId) {
    authorization.requireHumanAdminOrInstitutionalManager();
    return GoldenSetDetailResponse.from(service.get(versionId));
  }

  /** @param versionId borrador institucional
   * @return 204 si se borró el borrador que ninguna corrida usó */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/{versionId}")
  public ResponseEntity<Void> deleteDraft(@PathVariable UUID versionId) {
    var actor = authorization.requireHumanAdminOrInstitutionalManager();
    service.deleteUnusedDraft(versionId, actor);
    return ResponseEntity.noContent().build();
  }

  /** @param versionId borrador institucional
   * @param input caso a agregar
   * @return 201 con el caso agregado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{versionId}/cases")
  public ResponseEntity<GoldenSetCaseSummaryResponse> addCase(
      @PathVariable UUID versionId, @RequestBody GoldenSetCaseInputRequest input) {
    var actor = authorization.requireHumanAdminOrInstitutionalManager();
    var created = service.addCase(versionId, input.toInput(), actor);
    return ResponseEntity.created(URI.create(LOCATION + versionId + "/cases/" + created.id()))
        .body(GoldenSetCaseSummaryResponse.from(created));
  }

  /** @param versionId borrador institucional
   * @param caseId caso a actualizar
   * @param input contenido nuevo
   * @return el caso actualizado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PatchMapping("/{versionId}/cases/{caseId}")
  public GoldenSetCaseSummaryResponse updateCase(@PathVariable UUID versionId,
      @PathVariable UUID caseId, @RequestBody GoldenSetCaseInputRequest input) {
    var actor = authorization.requireHumanAdminOrInstitutionalManager();
    return GoldenSetCaseSummaryResponse.from(
        service.updateCase(versionId, caseId, input.toInput(), actor));
  }

  /** @param versionId borrador institucional
   * @param caseId caso a quitar
   * @return 204 */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/{versionId}/cases/{caseId}")
  public ResponseEntity<Void> deleteCase(@PathVariable UUID versionId, @PathVariable UUID caseId) {
    var actor = authorization.requireHumanAdminOrInstitutionalManager();
    service.deleteCase(versionId, caseId, actor);
    return ResponseEntity.noContent().build();
  }

  /** @param versionId borrador institucional
   * @return 200 con el aviso de si hay que recalibrar; no expira nada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{versionId}/publish")
  public ResponseEntity<GoldenSetPublicationResponse> publish(@PathVariable UUID versionId) {
    var actor = authorization.requireHumanAdminOrInstitutionalManager();
    return ResponseEntity.ok(GoldenSetPublicationResponse.from(service.publish(versionId, actor)));
  }

  /** @param versionId versión institucional publicada
   * @return 201 con el borrador siguiente, con los casos copiados */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_GOLDEN_SET_WRITE,
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/{versionId}/next-version")
  public ResponseEntity<CourseGoldenSetVersionResponse> createNextVersion(@PathVariable UUID versionId) {
    var actor = authorization.requireHumanAdminOrInstitutionalManager();
    var created = service.createNextVersion(versionId, actor);
    return ResponseEntity.created(URI.create(LOCATION + created.id()))
        .body(CourseGoldenSetVersionResponse.from(created));
  }

  /** @param items versiones institucionales */
  public record Page(List<CourseGoldenSetViewResponse> items) { }

  /** @param name nombre del golden set */
  public record CreateDraft(String name) { }
}
