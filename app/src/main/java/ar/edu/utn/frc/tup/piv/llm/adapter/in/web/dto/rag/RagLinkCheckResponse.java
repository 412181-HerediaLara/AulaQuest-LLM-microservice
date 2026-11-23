package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.application.service.RagLinkCheckService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

// Los motivos usan los mismos códigos y pistas que indexing_failure_* del
// material, salvo PAGE_WITHOUT_TEXT, propio de esta prueba.
/** Resultado de probar un enlace (issue #557); la falla solo si no es legible.
 * @param readable {@code true} si el tutor podría leer el enlace
 * @param failureReason motivo agregado
 * @param failureSubReason sub-código
 * @param hint explicación para el docente */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RagLinkCheckResponse(
    boolean readable,
    @JsonProperty("failure_reason") String failureReason,
    @JsonProperty("failure_sub_reason") String failureSubReason,
    String hint) {

  /** @param result resultado de la aplicación
   * @return el DTO de frontera */
  public static RagLinkCheckResponse from(RagLinkCheckService.Result result) {
    if (result.readable()) {
      return new RagLinkCheckResponse(true, null, null, null);
    }
    var diagnostic = result.diagnostic();
    return new RagLinkCheckResponse(false, diagnostic.reason(), diagnostic.subReason(), diagnostic.humanHint());
  }
}
