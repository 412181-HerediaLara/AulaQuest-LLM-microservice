package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.DraftSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationSpec;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistencia de los pedidos de generación y de su cola. Todo cambio de
 * estado es condicional al estado y al intento anteriores: un trabajo que
 * perdió su pedido (lo retomó otro tras vencer) no pisa al que lo tiene.
 */
public interface GenerationRequestStore {

  // Pedido a guardar; la huella detecta la clave reusada con otro pedido.
  record NewRequest(
      UUID courseCohortId,
      UUID requestedBy,
      UUID idempotencyKey,
      GenerationSpec spec,
      String requestHash,
      GenerationRequest.Trace trace) { }

  /**
   * Resultado de guardar.
   *
   * @param request el pedido, nuevo o el que ya existía con esa clave
   * @param requestHash huella del pedido guardado
   * @param created verdadero si se creó ahora, falso si ya existía
   */
  record Saved(GenerationRequest request, String requestHash, boolean created) { }

  /**
   * Guarda el pedido en estado pendiente, o devuelve el existente si la clave
   * de idempotencia ya se usó para ese docente y curso-cohorte.
   *
   * @param request pedido a guardar
   * @return el pedido y si se creó
   */
  Saved saveIfAbsent(NewRequest request);

  /**
   * Serializa los pedidos concurrentes del docente en el curso-cohorte hasta
   * que termine la transacción actual, para que el cupo no se exceda.
   *
   * @param courseCohortId curso-cohorte
   * @param requestedBy docente
   */
  void lockOwner(UUID courseCohortId, UUID requestedBy);

  /**
   * Cuenta los pedidos aceptados del docente desde un instante.
   *
   * @param courseCohortId curso-cohorte
   * @param requestedBy docente
   * @param since desde cuándo se cuenta, inclusive
   * @return cantidad de pedidos aceptados, cualquiera sea su estado
   */
  int countSince(UUID courseCohortId, UUID requestedBy, java.time.Instant since);

  /**
   * Busca un pedido por su clave de idempotencia.
   *
   * @param courseCohortId curso-cohorte
   * @param requestedBy docente
   * @param idempotencyKey clave de idempotencia
   * @return el pedido ya guardado con esa clave, vacío si no hay
   */
  Optional<Saved> findByKey(UUID courseCohortId, UUID requestedBy, UUID idempotencyKey);

  /**
   * Busca un pedido del docente en el curso-cohorte.
   *
   * @param courseCohortId curso-cohorte
   * @param requestedBy docente
   * @param id pedido
   * @return el pedido, vacío si no existe o es de otro docente u otro curso
   */
  Optional<GenerationRequest> find(UUID courseCohortId, UUID requestedBy, UUID id);

  /**
   * Pedidos del docente en el curso-cohorte, el más nuevo primero.
   *
   * @param courseCohortId curso-cohorte
   * @param requestedBy docente
   * @return hasta 100 pedidos
   */
  List<GenerationRequest> list(UUID courseCohortId, UUID requestedBy);

  /**
   * Última versión del borrador de cada pedido, en una sola consulta.
   *
   * @param courseCohortId curso-cohorte
   * @param requestIds pedidos
   * @return el resumen por pedido; un pedido sin borrador no aparece
   */
  Map<UUID, DraftSummary> draftSummaries(UUID courseCohortId, Collection<UUID> requestIds);

  /**
   * Toma de forma atómica el pedido más viejo que toque procesar: uno pendiente
   * cuya espera venció, o uno en generación cuyo intento superó el máximo. Lo
   * pasa a generando y cuenta el intento.
   *
   * @param maxRunning tiempo máximo de un intento antes de retomarlo
   * @return el pedido tomado, vacío si no hay ninguno
   */
  Optional<GenerationRequest> claimNext(Duration maxRunning);

  /**
   * Marca el pedido como listo.
   *
   * @param id pedido en generación
   * @param attempt intento que lo terminó
   * @return falso si ya no es de ese intento
   */
  boolean markReady(UUID id, int attempt);

  /**
   * Devuelve el pedido a pendiente para reintentarlo.
   * @param id pedido en generación
   * @param attempt intento que falló
   * @param delay espera antes del próximo intento
   * @param code código del fallo
   * @return falso si ya no es de ese intento
   */
  boolean retryLater(UUID id, int attempt, Duration delay, String code);

  /**
   * Deja el pedido fallido con su motivo.
   * @param id pedido en generación
   * @param attempt intento que falló
   * @param code código corto del fallo
   * @param detail explicación apta para el docente
   * @return falso si ya no es de ese intento
   */
  boolean fail(UUID id, int attempt, String code, String detail);
}
