package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Fallo seguro de un pedido: código estable y detalle sin secretos ni prompts.
 * @param code código estable para el cliente
 * @param detailSafe detalle apto para el docente */
public record AuthoringFailure(String code, String detailSafe) { }
