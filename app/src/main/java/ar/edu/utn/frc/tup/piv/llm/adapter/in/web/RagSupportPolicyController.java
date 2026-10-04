package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagSupportSettingsPort.RagSupportSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagSupportPolicyService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.OffsetDateTime;
import java.util.UUID;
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
  @GetMapping
  public SupportPolicyView get() {
    authorization.requireAdmin();
    return SupportPolicyView.of(policies.current());
  }

  /** Reemplaza la política. Valores fuera de rango responden 422 (las
   * invariantes son las del constructor de {@link SupportPolicy}).
   * @param body nuevos parámetros
   * @return la política aplicada */
  @PutMapping
  public SupportPolicyView put(@Valid @RequestBody SupportPolicyInput body) {
    var actor = authorization.requireAdmin();
    return SupportPolicyView.of(
        policies.replace(
            new SupportPolicy(body.minScore(), body.topK(), body.minChunks()),
            body.excludeSuspectChunks(),
            actor));
  }

  /** @param minScore similitud coseno mínima, entre -1 y 1
   * @param topK fragmentos mejor puntuados que se consideran (>= 1)
   * @param minChunks fragmentos sobre el umbral que hacen falta (1..topK)
   * @param excludeSuspectChunks si se excluyen del contexto los fragmentos
   *     marcados con patrones de instrucción (#3960); si falta se conserva */
  public record SupportPolicyInput(
      @NotNull Double minScore,
      @NotNull Integer topK,
      @NotNull Integer minChunks,
      Boolean excludeSuspectChunks) { }

  /** @param minScore similitud coseno mínima
   * @param topK fragmentos considerados
   * @param minChunks fragmentos sobre el umbral requeridos
   * @param excludeSuspectChunks si se excluyen del contexto los fragmentos marcados
   * @param updatedAt último cambio
   * @param updatedBy ADMIN del último cambio, o {@code null} si son los defaults */
  public record SupportPolicyView(
      double minScore,
      int topK,
      int minChunks,
      boolean excludeSuspectChunks,
      OffsetDateTime updatedAt,
      UUID updatedBy) {
    static SupportPolicyView of(RagSupportSettings settings) {
      SupportPolicy policy = settings.policy();
      return new SupportPolicyView(
          policy.minScore(), policy.topK(), policy.minChunks(), settings.excludeSuspectChunks(),
          settings.updatedAt(), settings.updatedBy());
    }
  }
}
