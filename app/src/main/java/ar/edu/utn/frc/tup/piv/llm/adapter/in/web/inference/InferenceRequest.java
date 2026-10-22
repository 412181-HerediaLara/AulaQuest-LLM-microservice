package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference;

import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.Message;
import java.util.List;
import java.util.UUID;

/** @param inferenceId id del llamador (igual a Idempotency-Key)
 * @param requestSha256 hash de los bytes exactos del cuerpo
 * @param evaluatorEnabled flag del llamador, o {@code null} si no vino
 * @param messages mensajes ya armados
 * @param outputSchema esquema de salida, como JSON
 * @param bounds cotas y referencia del llamador */
record InferenceRequest(UUID inferenceId, String requestSha256, Boolean evaluatorEnabled,
    List<Message> messages, String outputSchema, Bounds bounds) {

  /** @param maxOutputTokens tope de salida, o {@code null}
   * @param timeoutMs tope de ejecución, o {@code null}
   * @param externalReference referencia opaca, o {@code null} */
  record Bounds(Integer maxOutputTokens, Long timeoutMs, String externalReference) { }
}
