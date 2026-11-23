package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.SummaryPlan;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Cola de los PDF del cuaderno (V330, SDD 22): un trabajo por PDF, con el
 * plan, la configuración y las fuentes congeladas al pedirlo; se reclama con
 * {@code SKIP LOCKED}. */
public interface NotebookPdfJobPort {
  /** Intentos por ronda antes de dejar el PDF fallido; agotados, el
   * trabajo no se vuelve a reclamar. */
  int MAX_ATTEMPTS = 3;

  /** Las fuentes elegidas al pedirlo.
   * @param courseDocuments documentos del curso
   * @param ownSources fuentes propias */
  record Selection(Set<UUID> courseDocuments, Set<UUID> ownSources) {
    /** Copias defensivas. */
    public Selection {
      courseDocuments = Set.copyOf(courseDocuments);
      ownSources = Set.copyOf(ownSources);
    }
  }

  /** Interacciones que se cobraron al pedirlo, para devolverlas si falla.
   * @param period DAILY, WEEKLY o MONTHLY
   * @param periodStart primer día del período
   * @param count cuántas */
  record Charge(String period, LocalDate periodStart, int count) { }

  /** Lo congelado del pedido.
   * @param messageId resumen del que sale
   * @param conversationId conversación del resumen, o {@code null}
   * @param plan plan del resumen
   * @param config cómo es el documento
   * @param selection fuentes elegidas */
  record Frozen(UUID messageId, UUID conversationId, SummaryPlan plan, PdfConfig config, Selection selection) { }

  // Un trabajo nuevo.
  // - sourceId: fuente PDF que se llena
  // - courseCohortId: curso
  // - learnerId: alumno
  // - frozen: lo congelado del pedido
  // - lane: con qué key se genera
  // - charge: interacciones cobradas, o null
  // - key: Idempotency-Key del pedido
  // - trace: X-Request-Id y traceparent del pedido
  record NewJob(UUID sourceId, UUID courseCohortId, UUID learnerId, Frozen frozen, Lane lane, Charge charge,
      UUID key, NotebookSourcePort.Trace trace) { }

  // Un trabajo reclamado.
  // - id: trabajo
  // - sourceId: fuente PDF
  // - organizationId: organización
  // - courseCohortId: curso
  // - learnerId: alumno
  // - frozen: lo congelado del pedido, o null si ya no se puede leer
  // - lane: con qué key se genera
  // - charge: interacciones cobradas, o null
  // - token: reclamo
  // - attempts: intentos, contando este
  // - trace: X-Request-Id y traceparent del pedido
  record Job(UUID id, UUID sourceId, UUID organizationId, UUID courseCohortId, UUID learnerId, Frozen frozen,
      Lane lane, Charge charge, UUID token, int attempts, NotebookSourcePort.Trace trace) { }

  /** Un PDF listo para descargar.
   * @param name nombre de la fuente
   * @param bytes el archivo
   * @param pages cuántas hojas tiene */
  record StoredFile(String name, byte[] bytes, int pages) { }

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param key Idempotency-Key del pedido
   * @return la fuente del PDF que ya se pidió con esa clave */
  Optional<UUID> sourceByKey(UUID courseCohortId, UUID learnerId, UUID key);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @return si ya hay un PDF en preparación */
  boolean hasActive(UUID courseCohortId, UUID learnerId);

  /** Encola el trabajo y deja la fuente fuera de la cola de lectura hasta que
   * el PDF esté.
   * @param job trabajo nuevo */
  void insert(NewJob job);

  /** @param lease plazo del reclamo
   * @return el próximo trabajo con intentos disponibles, si hay */
  Optional<Job> claimNext(Duration lease);

  /** Los trabajos cuyo último intento se cortó sin cerrarse: reclamo
   * vencido con {@link #MAX_ATTEMPTS}. Quedan como estaban.
   * @return los trabajos agotados, para dejarlos fallidos */
  List<Job> exhausted();

  /** @param id trabajo
   * @param token reclamo
   * @param lease plazo nuevo
   * @return si el reclamo sigue siendo de este worker */
  boolean extend(UUID id, UUID token, Duration lease);

  /** Guarda el PDF y lo pasa a la cola de lectura, que lo indexa como un archivo.
   * @param job trabajo
   * @param bytes el PDF
   * @param pages hojas
   * @return si el trabajo seguía siendo de este worker y la fuente existía */
  boolean complete(Job job, byte[] bytes, int pages);

  /** @param id trabajo
   * @param token reclamo
   * @param backoff espera hasta el próximo intento
   * @return si se reprogramó */
  boolean retryLater(UUID id, UUID token, Duration backoff);

  /** Deja el trabajo y su fuente fallidos y devuelve lo cobrado, todo junto:
   * si la devolución falla, el trabajo sigue como estaba.
   * @param job trabajo
   * @param code motivo interno
   * @param refund devuelve las interacciones del trabajo
   * @return si el trabajo seguía siendo de este worker */
  boolean fail(Job job, String code, Runnable refund);

  /** Vuelve a encolar el trabajo fallido de una fuente.
   * @param sourceId fuente PDF
   * @param courseCohortId curso
   * @param learnerId alumno
   * @param charge interacciones cobradas por el reintento, o {@code null}
   * @return si había un trabajo fallido para esa fuente */
  boolean requeue(UUID sourceId, UUID courseCohortId, UUID learnerId, Charge charge);

  /** Un trabajo que falló al generar.
   * @param lane con qué key se generaba
   * @param pages hojas pedidas */
  record Failed(Lane lane, int pages) { }

  /** @param sourceId fuente PDF
   * @param courseCohortId curso
   * @param learnerId alumno
   * @return el trabajo fallido de esa fuente, si es un PDF del alumno que falló
   *     al generarse */
  Optional<Failed> failed(UUID sourceId, UUID courseCohortId, UUID learnerId);

  /** @param sourceId fuente PDF
   * @param courseCohortId curso
   * @param learnerId alumno
   * @return el archivo, si ya está */
  Optional<StoredFile> file(UUID sourceId, UUID courseCohortId, UUID learnerId);

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param sourceIds fuentes
   * @return las hojas de los PDF que ya están, por fuente */
  Map<UUID, Integer> pages(UUID courseCohortId, UUID learnerId, List<UUID> sourceIds);
}
