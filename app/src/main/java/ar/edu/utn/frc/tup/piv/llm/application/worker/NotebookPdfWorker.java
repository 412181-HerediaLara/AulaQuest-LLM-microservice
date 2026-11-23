package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.InteractionUsagePort.Lane;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfJobPort.Job;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPdfRendererPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.NotebookPdfWriter;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookPdfException;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfContent;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Genera los PDF del cuaderno (SDD 22, F14): reclama un trabajo, escribe las
 * secciones con el modelo, maqueta, y si sobra más de una hoja condensa una
 * vez. El PDF queda para descargar y pasa a la cola de lectura, que lo indexa
 * como un archivo. Un fallo del modelo se reintenta; al agotarse, la fuente
 * queda fallida y las interacciones se devuelven. */
@Component
@ConditionalOnProperty(prefix = "llm.agent.notebook", name = "enabled", havingValue = "true")
public class NotebookPdfWorker {
  /** Registro de diagnóstico; nunca incluye texto del plan, de las fuentes ni
   * del PDF. */
  private static final Logger LOG = LoggerFactory.getLogger(NotebookPdfWorker.class);
  /** Intentos antes de dejar el PDF fallido. */
  static final int MAX_ATTEMPTS = NotebookPdfJobPort.MAX_ATTEMPTS;
  /** Espera antes de cada reintento. */
  private static final List<Duration> BACKOFF = List.of(Duration.ofSeconds(30), Duration.ofMinutes(2));
  /** Plazo del reclamo; se renueva antes de cada llamado al modelo. */
  private static final Duration LEASE = Duration.ofMinutes(5);
  /** Hojas de más que se aceptan sin condensar (hojas aproximadas, ±1). */
  private static final int TOLERANCE = 1;
  /** Zona de la fecha de la portada. */
  private static final ZoneId ZONE = ZoneId.of("America/Argentina/Cordoba");
  /** Motivo de un fallo del modelo, que se reintenta. */
  static final String GENERATION_FAILED = "PDF_GENERATION_FAILED";
  /** Motivo de un trabajo que ya no se puede leer: no se reintenta. */
  static final String UNREADABLE = "PDF_UNREADABLE";

  /** Cola de los PDF. */
  private final NotebookPdfJobPort jobs;
  /** Redacción de las secciones. */
  private final NotebookPdfWriter writer;
  /** Maquetado. */
  private final SummaryPdfRendererPort renderer;
  /** Devolución de las interacciones. */
  private final NotebookPdfContext context;
  /** Organización del trabajo. */
  private final OrganizationScopeContext organizations;
  /** Reloj de la fecha de la portada. */
  private final Clock clock;

  /** @param jobsParam cola de los PDF
   * @param writerParam redacción de las secciones
   * @param rendererParam maquetado
   * @param contextParam devolución de las interacciones
   * @param organizationsParam organización del trabajo
   * @param clockParam reloj */
  public NotebookPdfWorker(NotebookPdfJobPort jobsParam, NotebookPdfWriter writerParam,
      SummaryPdfRendererPort rendererParam, NotebookPdfContext contextParam,
      OrganizationScopeContext organizationsParam, Clock clockParam) {
    this.jobs = jobsParam;
    this.writer = writerParam;
    this.renderer = rendererParam;
    this.context = contextParam;
    this.organizations = organizationsParam;
    this.clock = clockParam;
  }

  /** Procesa un PDF por vuelta. */
  @Scheduled(fixedDelayString = "${llm.agent.notebook.pdf.worker-delay-ms:5000}")
  public void poll() {
    // Cerrar los agotados y generar el siguiente van por separado: una falla en
    // uno no frena al otro.
    try {
      releaseAbandoned();
    } catch (RuntimeException unexpected) {
      LOG.warn("Cuaderno: falló el cierre de PDF agotados [motivo={}]", unexpected.getClass().getSimpleName());
    }
    try {
      processNext();
    } catch (RuntimeException unexpected) {
      LOG.warn("Cuaderno: falló una vuelta del worker de PDF [motivo={}]", unexpected.getClass().getSimpleName());
    }
  }

  // Un intento que se cortó sin cerrarse (el proceso cayó o tiró un Error) deja
  // el trabajo RUNNING; agotados los intentos, no se reclama más: queda fallido
  // y se devuelven las interacciones.
  /** @return cuántos trabajos se dejaron fallidos */
  public int releaseAbandoned() {
    int released = 0;
    for (Job job : jobs.exhausted()) {
      LOG.warn("Cuaderno: un PDF agotó sus intentos sin cerrarse [sourceId={}, intentos={}]",
          job.sourceId(), job.attempts());
      // Uno que no se puede cerrar no frena a los demás: queda para la próxima.
      try (var ignored = organizations.bindOrganization(job.organizationId())) {
        released += failAndRefund(job, GENERATION_FAILED) ? 1 : 0;
      } catch (RuntimeException notClosed) {
        LOG.warn("Cuaderno: no se pudo cerrar un PDF agotado [sourceId={}, motivo={}]", job.sourceId(),
            notClosed.getClass().getSimpleName());
      }
    }
    return released;
  }

  /** @return si había un PDF para generar */
  public boolean processNext() {
    var claimed = jobs.claimNext(LEASE);
    if (claimed.isEmpty()) {
      return false;
    }
    Job job = claimed.get();
    try (var ignored = organizations.bindOrganization(job.organizationId());
        var unused = WorkerCorrelation.bind(job.trace().requestId(), job.trace().traceparent(),
            job.courseCohortId())) {
      if (job.frozen() == null) {
        LOG.warn("Cuaderno: un PDF no se puede leer, queda fallido [sourceId={}]", job.sourceId());
        failAndRefund(job, UNREADABLE);
        return true;
      }
      try {
        generate(job);
      } catch (RuntimeException failure) {
        close(job, failure);
      }
    }
    return true;
  }

  private void generate(Job job) {
    var frozen = job.frozen();
    var student = CallerIdentity.ofUser(job.learnerId(), job.trace().requestId(), job.trace().traceparent());
    var request = new NotebookPdfWriter.Request(job.id(), job.token(), student, job.courseCohortId(),
        frozen.conversationId(), new NotebookPdfWriter.Frozen(frozen.plan(), frozen.config(),
            frozen.selection().courseDocuments(), frozen.selection().ownSources(), job.lane() == Lane.STUDENT_KEY),
        () -> jobs.extend(job.id(), job.token(), LEASE));
    PdfContent content = writer.write(request);
    LocalDate today = LocalDate.now(clock.withZone(ZONE));
    var rendered = renderer.render(content, frozen.config(), today);
    int extra = rendered.pages() - frozen.config().pages() - TOLERANCE;
    if (extra > 0) {
      rendered = renderer.render(writer.condense(request, content, extra), frozen.config(), today);
    }
    if (jobs.complete(job, rendered.bytes(), rendered.pages())) {
      LOG.info("Cuaderno: PDF generado [sourceId={}, hojas={}]", job.sourceId(), rendered.pages());
    } else {
      LOG.info("Cuaderno: el PDF {} se borró o lo tomó otro worker mientras se generaba", job.sourceId());
    }
  }

  private void close(Job job, RuntimeException failure) {
    String code = codeOf(failure);
    LOG.warn("Cuaderno: no se pudo generar un PDF [sourceId={}, intento={}, motivo={}, codigo={}]",
        job.sourceId(), job.attempts(), failure.getClass().getSimpleName(), code);
    if (GENERATION_FAILED.equals(code) && job.attempts() < MAX_ATTEMPTS) {
      jobs.retryLater(job.id(), job.token(), BACKOFF.get(Math.min(job.attempts(), BACKOFF.size()) - 1));
      return;
    }
    failAndRefund(job, code);
  }

  private boolean failAndRefund(Job job, String code) {
    return jobs.fail(job, code,
        () -> context.release(job.courseCohortId(), job.learnerId(), job.lane(), job.charge()));
  }

  /** @param failure lo que falló
   * @return el motivo que
   *     {@link ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFailure}
   *     traduce */
  static String codeOf(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof NotebookPdfException pdf) {
        return pdf.code();
      }
      if (cause instanceof EconomicFailure) {
        return "PDF_CREDITS_EXHAUSTED";
      }
      if (cause instanceof CodedException coded && CatalogCodes.LLM_STUDENT_KEY_FAILED.equals(coded.code())) {
        return "PDF_STUDENT_KEY_FAILED";
      }
    }
    return GENERATION_FAILED;
  }
}
