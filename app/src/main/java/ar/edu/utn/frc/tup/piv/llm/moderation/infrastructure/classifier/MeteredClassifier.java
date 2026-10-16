package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;

/** Clasificador real que, además del veredicto, informa los tokens que gastó
 * el proveedor. El AI Gateway los usa para registrar uso y costo; el
 * {@link ClassificationResult} no cambia, así que los contratos de moderación
 * quedan intactos. */
public interface MeteredClassifier extends ModerationClassifierPort {

  /** @param request candidato y contexto
   * @return veredicto en formato común y el uso informado por el proveedor */
  Metered classifyMetered(ClassificationRequest request);

  /** @param request candidato y contexto
   * @return solo el veredicto, sin el consumo */
  @Override
  default ClassificationResult classify(ClassificationRequest request) {
    return classifyMetered(request).result();
  }

  /** Tokens que informó el proveedor.
   * @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida */
  record Usage(int inputTokens, int outputTokens) { }

  /** Veredicto con su consumo.
   * @param result veredicto en formato común
   * @param usage tokens informados por el proveedor, o {@code null} si no los
   *     informa (el gateway estima entonces la entrada) */
  record Metered(ClassificationResult result, Usage usage) { }
}
