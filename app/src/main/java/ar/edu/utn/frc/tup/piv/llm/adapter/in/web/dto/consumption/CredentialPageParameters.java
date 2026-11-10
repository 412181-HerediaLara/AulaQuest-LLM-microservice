package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import org.springframework.web.bind.annotation.BindParam;

/** Paginación opcional del listado de credenciales; cualquiera la activa.
 * @param page página desde cero
 * @param size filas por página, 1 a 100
 * @param query nombre de key, proveedor o protocolo ({@code q})
 * @param sort columna y dirección, ej. {@code remaining-desc} */
public record CredentialPageParameters(Integer page, Integer size,
    @BindParam("q") String query, String sort) {

  /** @return si se pidió alguno de los parámetros de paginación */
  public boolean requested() {
    return page != null || size != null || query != null || sort != null;
  }
}
