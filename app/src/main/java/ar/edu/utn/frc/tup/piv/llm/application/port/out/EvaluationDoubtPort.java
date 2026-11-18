package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistencia de las dudas de la IA sobre una nota (evaluador sostenible, R1). */
public interface EvaluationDoubtPort {

  /** Registra la duda. Un intento con duda ya registrada no inserta nada.
   * @param doubt duda a registrar
   * @return {@code true} si se insertó, {@code false} si el intento ya tenía una */
  boolean insert(EvaluationDoubt doubt);

  /** @param attemptId intento
   * @return su duda, si la tiene */
  Optional<EvaluationDoubt> findByAttempt(UUID attemptId);

  /** Lee la duda y toma su lock de fila hasta el fin de la transacción, para
   * serializar al docente y al worker. Exige una transacción abierta.
   * @param attemptId intento
   * @return su duda bloqueada, si la tiene */
  Optional<EvaluationDoubt> lockByAttempt(UUID attemptId);

  /** Bloquea las dudas abiertas ya vencidas, saltando las que otra
   * transacción tomó (SKIP LOCKED). Exige una transacción abierta.
   * @param now instante de corte
   * @param limit máximo de dudas a tomar
   * @return dudas vencidas y bloqueadas, de la más antigua a la más nueva */
  List<EvaluationDoubt> lockDue(Instant now, int limit);

  /** Resuelve la duda si sigue abierta: UNDER_REVIEW hacia un estado final,
   * validado por el dominio.
   * @param current duda tal como se leyó
   * @param target estado destino
   * @param resolution momento, docente y corrección de la resolución
   * @return la duda resuelta, o vacío si otra transacción la resolvió antes */
  Optional<EvaluationDoubt> resolve(
      EvaluationDoubt current, EvaluationDoubtState target, EvaluationDoubt.Resolution resolution);
}
