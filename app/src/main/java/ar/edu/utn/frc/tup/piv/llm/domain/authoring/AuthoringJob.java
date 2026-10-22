package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.UUID;

/** @param id trabajo guardado del asistente, el que consulta el docente
 * @param owner curso-cohorte y quién lo pidió
 * @param kind qué arma
 * @param status estado actual
 * @param attempts intentos usados
 * @param payload entrada (mientras corre), resultado y código de fallo */
public record AuthoringJob(
    UUID id, Owner owner, AuthoringJobKind kind, AuthoringJobStatus status, int attempts, Payload payload) {

  /** @param courseCohortId curso-cohorte
   * @param requestedBy usuario que lo pidió, o {@code null} si fue un servicio */
  public record Owner(UUID courseCohortId, UUID requestedBy) { }

  /** @param input entrada en JSON, o {@code null} si ya se borró
   * @param result resultado en JSON, o {@code null}
   * @param failureCode código de fallo, o {@code null} */
  public record Payload(String input, String result, String failureCode) { }
}
