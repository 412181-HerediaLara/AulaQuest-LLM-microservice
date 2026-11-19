package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDoubtView;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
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

  /** Pregunta, sin filtrar por organización, si la nota sigue retenida.
   * Solo responde un booleano sobre un intento único de la plataforma, así
   * que no filtra datos ajenos; lo usa la lectura del alumno.
   * @param attemptId intento
   * @return {@code true} si su duda está en revisión */
  boolean isUnderReview(UUID attemptId);

  /** Lee, para el docente, las dudas de varios intentos de la organización
   * activa, con el veredicto del equipo cuando la evaluación lo tiene.
   * @param attemptIds intentos a consultar
   * @return la vista de cada intento que tiene duda, por intento */
  Map<UUID, AiDoubtView> viewsByAttempts(Collection<UUID> attemptIds);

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

  // Excluir los que fallan evita que una duda imposible de liberar, siempre
  // la más vieja, tape a las demás.
  /** Lista, sin bloquear, los intentos con duda abierta vencida, del más
   * antiguo al más nuevo, sin los excluidos.
   * @param now instante de corte
   * @param excluded intentos que no se devuelven
   * @param limit máximo de intentos a devolver
   * @return intentos con duda vencida */
  List<UUID> dueAttemptIds(Instant now, Collection<UUID> excluded, int limit);

  /** Bloquea la duda de un intento solo si sigue abierta y vencida; si otra
   * transacción la tiene, la saltea (SKIP LOCKED). Exige transacción abierta.
   * @param attemptId intento
   * @param now instante de corte
   * @return la duda bloqueada, o vacío si ya no corresponde o la tiene otro */
  Optional<EvaluationDoubt> lockDueByAttempt(UUID attemptId, Instant now);

  /** @param dueBefore instante de corte
   * @return dudas abiertas que vencieron en ese instante o antes */
  long countDueBefore(Instant dueBefore);

  /** Resuelve la duda si sigue abierta: UNDER_REVIEW hacia un estado final,
   * validado por el dominio.
   * @param current duda tal como se leyó
   * @param target estado destino
   * @param resolution momento, docente y corrección de la resolución
   * @return la duda resuelta, o vacío si otra transacción la resolvió antes */
  Optional<EvaluationDoubt> resolve(
      EvaluationDoubt current, EvaluationDoubtState target, EvaluationDoubt.Resolution resolution);
}
