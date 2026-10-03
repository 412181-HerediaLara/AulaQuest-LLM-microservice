package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;

/**
 * Produce el contenido de un pedido de generación. En la primera entrega lo
 * implementa un generador simulado; el real llega con la historia de las
 * preguntas teóricas. Quien lo implemente debe ser idempotente por pedido:
 * si el trabajo reintenta o retoma un pedido no puede duplicar el resultado.
 */
public interface DraftProducerPort {

  /**
   * Genera el contenido del pedido.
   *
   * @param request pedido en generación
   * @throws RuntimeException si no pudo generarlo; el trabajo decide si reintenta
   */
  void produce(GenerationRequest request);
}
