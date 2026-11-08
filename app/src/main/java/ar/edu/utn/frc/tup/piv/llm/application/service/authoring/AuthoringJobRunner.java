package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuthoringJobStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.RowOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiDisabledException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseCohortNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJob;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.InvalidAuthoringOutputException;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

/**
 * Corre de a un trabajo del asistente: lo toma, llama a su tarea dentro de
 * la atribución del curso y lo cierra, lo reintenta o lo deja fallido. Un
 * curso sin IA o sin presupuesto falla enseguida; nunca se inventa salida.
 */
@Service
@DetailedPromptEnabled
public class AuthoringJobRunner {
  /** Curso sin IA. */
  public static final String AI_DISABLED = "AI_DISABLED";
  /** Presupuesto diario agotado. */
  public static final String BUDGET_EXHAUSTED = "BUDGET_EXHAUSTED";
  /** Salida del modelo que no cumple la forma pedida. */
  public static final String INVALID_MODEL_OUTPUT = "INVALID_MODEL_OUTPUT";
  /** Falla inesperada (proveedor caído, timeout, sin modelo asignado). */
  public static final String AUTHORING_FAILED = "AUTHORING_FAILED";
  /** Intentos máximos por trabajo. */
  static final int MAX_ATTEMPTS = 3;
  /** Reserva de un intento: el golden set puede tomar 30 min (5 casos con
   * generación y evaluación de hasta 60 s, con 3 intentos del Gateway por
   * llamada), más margen para las esperas. */
  static final Duration LEASE = Duration.ofMinutes(35);
  /** Espera base entre intentos; crece con cada uno. */
  static final Duration RETRY_DELAY = Duration.ofSeconds(30);
  /** Logger del worker. */
  private static final Logger LOG = LoggerFactory.getLogger(AuthoringJobRunner.class);

  /** Cola de trabajos. */
  private final AuthoringJobStore store;
  /** Organización de cada trabajo mientras corre. */
  private final RowOrganizationScope rows;
  /** Tarea por tipo de trabajo. */
  private final Map<AuthoringJobKind, AuthoringTask> tasks = new EnumMap<>(AuthoringJobKind.class);

  /** @param storeParam cola de trabajos
   * @param tasksParam tareas disponibles
   * @param rowsParam organización de cada trabajo */
  public AuthoringJobRunner(AuthoringJobStore storeParam, List<AuthoringTask> tasksParam,
      RowOrganizationScope rowsParam) {
    this.store = storeParam;
    this.rows = rowsParam;
    tasksParam.forEach(task -> tasks.put(task.kind(), task));
  }

  /** @return si había un trabajo para correr */
  public boolean runNext() {
    var claimed = store.claimNext(LEASE, MAX_ATTEMPTS);
    claimed.ifPresent(this::processInItsOrganization);
    return claimed.isPresent();
  }

  // Corre en el hilo del scheduler: sin la organización del trabajo no hay
  // modelo ni key que elegir, así que falla en vez de quedar reintentando.
  private void processInItsOrganization(AuthoringJobStore.Claimed claimed) {
    AuthoringJob job = claimed.job();
    try {
      rows.call(claimed.organizationId(), job.owner().courseCohortId(), () -> {
        process(claimed);
        return null;
      });
    } catch (OrganizationScopeUnavailableException e) {
      settle(job, store.fail(job.id(), job.attempts(), AUTHORING_FAILED));
    }
  }

  private void process(AuthoringJobStore.Claimed claimed) {
    AuthoringJob job = claimed.job();
    putTrace(claimed.trace());
    try {
      AuthoringTask task = tasks.get(job.kind());
      if (task == null) {
        settle(job, store.fail(job.id(), job.attempts(), AUTHORING_FAILED));
        return;
      }
      var attribution = new AiCallAttribution(AiCallDomain.GENERATOR, job.owner().courseCohortId(),
          job.owner().requestedBy());
      String result = AiCallScope.with(attribution,
          () -> AiCallScope.withCalibrationAuthoring(() -> task.run(job.payload().input())));
      settle(job, store.complete(job.id(), job.attempts(), result));
    } catch (CourseAiDisabledException e) {
      settle(job, store.fail(job.id(), job.attempts(), AI_DISABLED));
    } catch (CourseCohortNotFoundException e) {
      settle(job, store.fail(job.id(), job.attempts(), AUTHORING_FAILED));
    } catch (BudgetExceededException e) {
      settle(job, store.fail(job.id(), job.attempts(), BUDGET_EXHAUSTED));
    } catch (InvalidAuthoringOutputException | InvalidModelResponseException e) {
      LOG.warn("Trabajo {} con salida inválida del modelo: {}", job.id(), e.getMessage());
      retryOrFail(job, INVALID_MODEL_OUTPUT);
    } catch (RuntimeException e) {
      LOG.warn("Falló el intento {} del trabajo {}", job.attempts(), job.id(), e);
      retryOrFail(job, AUTHORING_FAILED);
    } finally {
      MDC.clear();
    }
  }

  private void retryOrFail(AuthoringJob job, String code) {
    if (job.attempts() >= MAX_ATTEMPTS) {
      settle(job, store.fail(job.id(), job.attempts(), code));
    } else {
      settle(job, store.retryLater(job.id(), job.attempts(), RETRY_DELAY.multipliedBy(job.attempts()), code));
    }
  }

  // Si no se aplicó, otro intento retomó el trabajo y este resultado se
  // descarta.
  private static void settle(AuthoringJob job, boolean applied) {
    if (!applied) {
      LOG.warn("El trabajo {} ya no es del intento {}", job.id(), job.attempts());
    }
  }

  private static void putTrace(AuthoringJobStore.Trace trace) {
    if (trace == null) {
      return;
    }
    if (trace.requestId() != null) {
      MDC.put("requestId", trace.requestId());
    }
    if (trace.traceparent() != null) {
      MDC.put("traceparent", trace.traceparent());
    }
  }
}
