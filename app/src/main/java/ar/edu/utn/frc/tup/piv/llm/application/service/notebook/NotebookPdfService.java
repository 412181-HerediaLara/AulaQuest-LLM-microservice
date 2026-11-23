package ar.edu.utn.frc.tup.piv.llm.application.service.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourcePort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceState;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PageBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/** Resumen en PDF del cuaderno (SDD 22, F14): el alumno pide, desde el último
 * resumen y su plan, un PDF configurado en el modal. El pedido valida, cobra
 * las interacciones (una cada dos hojas, con el límite del curso o el techo de
 * la key propia) y deja la fuente en «Mis fuentes» junto con el trabajo que la
 * llena; el worker genera el documento. Nunca lo dispara el modelo. */
@Service
public class NotebookPdfService {
  /** Campo de las hojas en el pedido. */
  static final String PAGES_FIELD = "pages";

  /** Planes de los resúmenes. */
  private final SummaryPlanService plans;
  /** Límites del PDF del curso. */
  private final NotebookPdfSettingsService pdfSettings;
  /** Cola de los PDF. */
  private final NotebookPdfJobPort jobs;
  /** Fuentes propias. */
  private final NotebookSourcePort sources;
  /** Tope de archivos, que el PDF comparte con los archivos subidos. */
  private final NotebookFileGate files;
  /** Key, fuentes elegidas, cobro y etiquetas. */
  private final NotebookPdfContext context;
  /** Transacción del alta: fuente, cobro y trabajo juntos. */
  private final TransactionOperations transactions;

  /** @param plansParam planes de los resúmenes
   * @param pdfSettingsParam límites del PDF del curso
   * @param storesParam cola, fuentes propias y tope de archivos
   * @param contextParam key, fuentes elegidas, cobro y etiquetas
   * @param managerParam transacciones del datasource propio */
  public NotebookPdfService(SummaryPlanService plansParam, NotebookPdfSettingsService pdfSettingsParam,
      NotebookPdfStores storesParam, NotebookPdfContext contextParam, PlatformTransactionManager managerParam) {
    this.plans = plansParam;
    this.pdfSettings = pdfSettingsParam;
    this.jobs = storesParam.jobs();
    this.sources = storesParam.sources();
    this.files = storesParam.files();
    this.context = contextParam;
    this.transactions = new TransactionTemplate(managerParam);
  }

  /** Lo que el modal necesita para armarse.
   * @param enabled si el alumno puede crear un PDF en el curso
   * @param maxPages hojas máximas, o {@code null} si paga con su propia key
   * @param technicalMaxPages guarda técnica, que solo se muestra al pasarla
   * @param pagesPerInteraction hojas que cuestan una interacción */
  public record Status(boolean enabled, Integer maxPages, int technicalMaxPages, int pagesPerInteraction) { }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @return si puede crear PDF y con qué límites */
  public Status status(UUID courseCohortId, CallerIdentity student) {
    var properties = context.properties();
    var rules = pdfSettings.rules(courseCohortId);
    boolean ownKey = context.lane(courseCohortId, student) == Lane.STUDENT_KEY;
    return new Status(properties.enabled() && rules.enabled(), ownKey ? null : rules.maxPages(),
        properties.technicalMaxPages(), PageBudget.PAGES_PER_INTERACTION);
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param messageId resumen del que sale el PDF
   * @param config cómo es el documento
   * @param requestKey Idempotency-Key, o {@code null}
   * @return la fuente PDF en cola; repetir la clave devuelve la misma */
  public NotebookSource request(UUID courseCohortId, CallerIdentity student, UUID messageId, PdfConfig config,
      UUID requestKey) {
    UUID learner = student.delegatedUserId();
    UUID key = requestKey != null ? requestKey : UUID.randomUUID();
    var rules = enabledRules(courseCohortId);
    var existing = jobs.sourceByKey(courseCohortId, learner, key);
    if (existing.isPresent()) {
      return find(courseCohortId, learner, existing.get());
    }
    var ref = plans.requireSummary(courseCohortId, student, messageId);
    if (!ref.latest()) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_PLAN_NOT_LATEST,
          "Solo se puede crear el PDF del último resumen de la conversación");
    }
    var plan = plans.find(courseCohortId, learner, messageId).orElseThrow(() -> new CodedException(
        CatalogCodes.LLM_NOTEBOOK_PLAN_EMPTY, "El resumen no tiene plan: pedile al profesor que lo arme de nuevo"))
        .plan();
    Lane lane = context.lane(courseCohortId, student);
    requirePages(config.pages(), lane == Lane.COURSE ? rules.maxPages() : null);
    var selection = context.selection(courseCohortId, student, ref.conversationId());
    var trace = new NotebookSourcePort.Trace(student.requestId(), student.traceparent());
    var frozen = new NotebookPdfJobPort.Frozen(messageId, ref.conversationId(), plan, config, selection);
    UUID created = transactions.execute(status -> {
      sources.lockOwner(courseCohortId, learner);
      // Con el lock tomado: un pedido simultáneo con la misma clave ya pudo crearlo.
      var replayed = jobs.sourceByKey(courseCohortId, learner, key);
      if (replayed.isPresent()) {
        return replayed.get();
      }
      if (jobs.hasActive(courseCohortId, learner)) {
        throw new CodedException(CatalogCodes.LLM_NOTEBOOK_PDF_IN_PROGRESS,
            "Ya hay un PDF en preparación: esperá a que termine");
      }
      files.requireRoom(courseCohortId, learner, NotebookSourceKind.PDF);
      var charge = context.charge(courseCohortId, learner, lane, PageBudget.interactions(config.pages()));
      NotebookSource source = sources.insert(new NotebookSourcePort.NewSource(courseCohortId, learner,
          NotebookSourceKind.PDF, config.name(), null,
          new NotebookSourcePort.Content(hash(courseCohortId, learner, key), null, null), trace));
      jobs.insert(new NotebookPdfJobPort.NewJob(source.id(), courseCohortId, learner, frozen, lane, charge, key,
          trace));
      // Las etiquetas van en la misma transacción: si fallan, no queda un PDF
      // cobrado y encolado detrás de un error.
      context.label(courseCohortId, student, source.id(), config.labelIds());
      return source.id();
    });
    return find(courseCohortId, learner, created);
  }

  // Un PDF que falló al generarse vuelve a su cola y se cobra de nuevo (Q13):
  // al fallar se devolvieron las interacciones. Uno que falló al leerse sigue
  // el reintento de siempre.
  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param sourceId fuente
   * @return si era un PDF que falló al generarse y volvió a la cola */
  public boolean retryGeneration(UUID courseCohortId, CallerIdentity student, UUID sourceId) {
    UUID learner = student.delegatedUserId();
    var failed = jobs.failed(sourceId, courseCohortId, learner);
    if (failed.isEmpty()) {
      return false;
    }
    NotebookFailure failure = find(courseCohortId, learner, sourceId).failure();
    if (failure == null || !failure.retryable()) {
      return false;
    }
    // Se cobra de nuevo, así que rigen las mismas reglas que al pedirlo: el
    // docente o el ADMIN pudieron apagar el PDF o bajar las hojas.
    var rules = enabledRules(courseCohortId);
    requirePages(failed.get().pages(), failed.get().lane() == Lane.COURSE ? rules.maxPages() : null);
    return Boolean.TRUE.equals(transactions.execute(status -> {
      sources.lockOwner(courseCohortId, learner);
      if (jobs.hasActive(courseCohortId, learner)) {
        throw new CodedException(CatalogCodes.LLM_NOTEBOOK_PDF_IN_PROGRESS,
            "Ya hay un PDF en preparación: esperá a que termine");
      }
      var charge = context.charge(courseCohortId, learner, failed.get().lane(),
          PageBudget.interactions(failed.get().pages()));
      if (!jobs.requeue(sourceId, courseCohortId, learner, charge)) {
        status.setRollbackOnly();
        return false;
      }
      return true;
    }));
  }

  /** @param courseCohortId curso
   * @param student alumno autenticado
   * @param sourceId fuente PDF
   * @return el archivo; 404 si no es un PDF del alumno o si falló, 409
   *     si todavía se está generando */
  public NotebookPdfJobPort.StoredFile download(UUID courseCohortId, CallerIdentity student, UUID sourceId) {
    UUID learner = student.delegatedUserId();
    NotebookSource source = find(courseCohortId, learner, sourceId);
    if (source.kind() != NotebookSourceKind.PDF) {
      throw notFound();
    }
    var file = jobs.file(sourceId, courseCohortId, learner);
    if (file.isPresent()) {
      return file.get();
    }
    // Uno que falló no tiene archivo ni lo tendrá sin reintentarlo.
    if (source.state() == NotebookSourceState.FAILED) {
      throw new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND,
          "El PDF no se pudo generar: reintentalo desde «Mis fuentes»");
    }
    throw new CodedException(CatalogCodes.LLM_NOTEBOOK_PDF_NOT_READY, "El PDF todavía se está generando");
  }

  /** @param courseCohortId curso
   * @param learnerId alumno
   * @param sourceIds fuentes del alumno
   * @return las hojas de los PDF que ya están, por fuente */
  public Map<UUID, Integer> pages(UUID courseCohortId, UUID learnerId, List<UUID> sourceIds) {
    return jobs.pages(courseCohortId, learnerId, sourceIds);
  }

  private NotebookPdfSettingsService.Rules enabledRules(UUID courseCohortId) {
    // La causa va en params.reason, en orden: el servicio, el ADMIN, el docente.
    if (!context.properties().enabled()) {
      throw disabled("SERVICE", "Los resúmenes en PDF no están disponibles en este momento");
    }
    var rules = pdfSettings.rules(courseCohortId);
    if (!rules.enabled()) {
      throw "ORGANIZATION".equals(pdfSettings.switchedOffBy(courseCohortId))
          ? disabled("ORGANIZATION", "La institución no permite crear resúmenes en PDF")
          : disabled("COURSE", "El curso no permite crear resúmenes en PDF");
    }
    return rules;
  }

  private static CodedException disabled(String reason, String detail) {
    return new CodedException(CatalogCodes.LLM_NOTEBOOK_PDF_DISABLED, detail, Map.of("reason", reason));
  }

  private void requirePages(int pages, Integer courseMax) {
    int technical = context.properties().technicalMaxPages();
    int max = courseMax == null ? technical : Math.min(courseMax, technical);
    if (pages > max) {
      throw CatalogCodes.unprocessable("El PDF puede tener hasta " + max + " hojas", PAGES_FIELD,
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("min", 1, "max", max));
    }
  }

  private NotebookSource find(UUID courseCohortId, UUID learner, UUID sourceId) {
    return sources.find(sourceId, courseCohortId, learner).orElseThrow(NotebookPdfService::notFound);
  }

  private static CodedException notFound() {
    return new CodedException(CatalogCodes.LLM_NOTEBOOK_SOURCE_NOT_FOUND, "Fuente no encontrada");
  }

  // Cada PDF es distinto aunque salga del mismo resumen: la huella es la del pedido.
  private static String hash(UUID courseCohortId, UUID learner, UUID key) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(
          ("pdf:" + courseCohortId + ":" + learner + ":" + key).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException("SHA-256 requerido por Java", impossible);
    }
  }
}
