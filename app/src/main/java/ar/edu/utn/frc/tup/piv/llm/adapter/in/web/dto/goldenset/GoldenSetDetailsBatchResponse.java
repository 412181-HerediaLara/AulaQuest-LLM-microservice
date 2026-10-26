package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset;

import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import java.util.List;

/** Detalles solicitados, conservando el orden de las versiones de entrada.
 * @param items detalles en el mismo orden de la solicitud.
 */
public record GoldenSetDetailsBatchResponse(List<GoldenSetDetailResponse> items) {
  /** @param details modelos de dominio devueltos por el servicio.
   * @return respuesta de frontera HTTP.
   */
  public static GoldenSetDetailsBatchResponse from(List<GoldenSetDetail> details) {
    return new GoldenSetDetailsBatchResponse(details.stream().map(GoldenSetDetailResponse::from).toList());
  }
}
