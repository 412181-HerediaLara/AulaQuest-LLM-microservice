package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagSupportPolicyRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag.RagSupportPolicyResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagSupportPolicyService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Consulta y edición por ADMIN de la política de respaldo del chat RAG
 * (LLM-EP09-H04, Taiga #3955): umbral de similitud, top-k y mínimo de
 * fragmentos. Aplica en la próxima pregunta, sin redeploy. Exige rol ADMIN
 * además del servicio y scope de la configuración global de IA (RF-IA-24). */
@RestController
@RequestMapping("${app.api.private-path}/admin/rag/support-policy")
public class RagSupportPolicyController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";

  /** Consulta y reemplazo de la política. */
  private final RagSupportPolicyService policies;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** @param policiesParam consulta y reemplazo de la política
   * @param authorizationParam resolución de identidad del llamador */
  public RagSupportPolicyController(
      RagSupportPolicyService policiesParam, GoldenSetAuthorization authorizationParam) {
    this.policies = policiesParam;
    this.authorization = authorizationParam;
  }

  /** @return la política vigente y quién la cambió por última vez */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rag-admin.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public RagSupportPolicyResponse get() {
    authorization.requirePermittedAdminOrService();
    return RagSupportPolicyResponse.from(policies.current());
  }

  /** Reemplaza la política. Valores fuera de rango responden 422 (las
   * invariantes son las del constructor de {@code SupportPolicy}).
   * @param body nuevos parámetros
   * @return la política aplicada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.rag-admin.write",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping
  public RagSupportPolicyResponse put(@Valid @RequestBody RagSupportPolicyRequest body) {
    var actor = authorization.requirePermittedAdminOrService();
    return RagSupportPolicyResponse.from(
        policies.replace(body.toPolicy(), body.excludeSuspectChunks(), actor));
  }
}
