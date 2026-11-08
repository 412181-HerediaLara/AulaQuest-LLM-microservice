package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.application.service.RowOrganizationScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DraftProducerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GenerationRequestStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseAiGuard;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GenerationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InsufficientMaterialException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.InvalidGenerationRequestException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.PersonalKeyFailureException;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.RetryPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Procesa de a un pedido: lo toma de la cola, le pide el contenido al
 * productor y lo deja listo, lo devuelve a pendiente para reintentarlo o lo
 * deja fallido con su motivo. Un pedido que no puede resolverse reintentando
 * (material insuficiente, pedido inválido) falla de inmediato.
 */
@Service
@GenerationJobsEnabled
public class GenerationJobRunner {

  /** Código del fallo cuando el curso no tiene IA habilitada. */
  public static final String AI_DISABLED = "AI_DISABLED";
  /** Código del fallo por material insuficiente. */
  public static final String INSUFFICIENT_MATERIAL = "INSUFFICIENT_MATERIAL";
  /** Código del fallo por pedido inválido al procesarlo. */
  public static final String INVALID_REQUEST = "INVALID_REQUEST";
  /** Código del fallo inesperado del generador. */
  public static final String GENERATION_FAILED = "GENERATION_FAILED";
  /** Código del pedido que agotó sus intentos sin terminar. */
  public static final String ATTEMPTS_EXHAUSTED = "ATTEMPTS_EXHAUSTED";
  /** Falló la key personal del docente: reintentar no la arregla. */
  public static final String PERSONAL_KEY_FAILED = "PERSONAL_KEY_FAILED";

  /** Detalle cuando el curso no tiene IA habilitada. */
  private static final String AI_DISABLED_DETAIL = "Este curso no usa IA.";
  /** Detalle genérico: el motivo interno queda en los registros, no en la respuesta. */
  private static final String GENERIC_DETAIL =
      "La generación falló; si se repite, informá el identificador del pedido";
  /** Detalle del pedido que agotó sus intentos sin terminar. */
  private static final String EXHAUSTED_DETAIL =
      "El pedido no terminó dentro de los intentos permitidos";
  /** Largo máximo del detalle de un fallo de dominio. */
  private static final int MAX_DETAIL_CHARS = 300;
  /** Logger del trabajo. */
  private static final Logger LOG = LoggerFactory.getLogger(GenerationJobRunner.class);

  /** Cola de pedidos. */
  private final GenerationRequestStore store;
  /** Productor del contenido. */
  private final DraftProducerPort producer;
  /** Reintentos y tiempos. */
  private final RetryPolicy policy;
  /** Guarda que verifica si el curso tiene IA habilitada. */
  private final CourseAiGuard guard;

  /** Organización de cada pedido mientras corre. */
  private final RowOrganizationScope rows;

  /**
   * Crea el runner con guarda permisiva por defecto.
   *
   * @param storeParam cola de pedidos
   * @param producerParam productor del contenido
   * @param policyParam política de reintentos
   * @param rowsParam organización de cada pedido
   */
  public GenerationJobRunner(
      GenerationRequestStore storeParam, DraftProducerPort producerParam, RetryPolicy policyParam,
      RowOrganizationScope rowsParam) {
    this(
        storeParam,
        producerParam,
        policyParam,
        new CourseAiGuard(id -> CourseAiMode.AI_ENABLED),
        rowsParam);
  }

  /** Crea el runner con guarda explícita.
   * @param storeParam cola de pedidos
   * @param producerParam productor del contenido
   * @param policyParam política de reintentos
   * @param guardParam guarda que verifica el modo de IA del curso
   * @param rowsParam organización de cada pedido */
  @Autowired
  public GenerationJobRunner(
      GenerationRequestStore storeParam,
      DraftProducerPort producerParam,
      RetryPolicy policyParam,
      CourseAiGuard guardParam,
      RowOrganizationScope rowsParam) {
    this.store = storeParam;
    this.producer = producerParam;
    this.policy = policyParam;
    this.guard = guardParam;
    this.rows = rowsParam;
  }

  /**
   * Toma y procesa el pedido más viejo que toque, si hay alguno.
   *
   * @return si había un pedido para procesar
   */
  public boolean runNext() {
    var claimed = store.claimNext(policy.maxRunning());
    claimed.ifPresent(this::processInItsOrganization);
    return claimed.isPresent();
  }

  // Corre en el hilo del scheduler: el modelo, la key y el tope son los de la
  // organización del curso. Sin ella el pedido falla en vez de reintentar.
  private void processInItsOrganization(GenerationRequest request) {
    try {
      rows.run(request.courseCohortId(), () -> process(request));
    } catch (OrganizationScopeUnavailableException e) {
      settled(request, store.fail(request.id(), request.state().attempts(), GENERATION_FAILED, GENERIC_DETAIL));
    }
  }

  private void process(GenerationRequest request) {
    putTrace(request.trace());
    try {
      if (!guard.allows(request.courseCohortId())) {
        settled(
            request,
            store.fail(request.id(), request.state().attempts(), AI_DISABLED, AI_DISABLED_DETAIL));
      } else if (request.state().attempts() > policy.maxAttempts()) {
        settled(
            request,
            store.fail(request.id(), request.state().attempts(), ATTEMPTS_EXHAUSTED, EXHAUSTED_DETAIL));
      } else {
        produce(request);
      }
    } finally {
      MDC.clear();
    }
  }

  private void produce(GenerationRequest request) {
    try {
      producer.produce(request);
      settled(request, store.markReady(request.id(), request.state().attempts()));
    } catch (PersonalKeyFailureException e) {
      LOG.warn("Pedido {}: falló la key personal del docente", request.id());
      settled(request, store.fail(request.id(), request.state().attempts(), PERSONAL_KEY_FAILED,
          PersonalKeyFailureException.DETAIL));
    } catch (InsufficientMaterialException | InvalidGenerationRequestException e) {
      LOG.warn("Pedido {} sin solución por reintento: {}", request.id(), e.getMessage());
      settled(request, store.fail(request.id(), request.state().attempts(), codeOf(e), detailOf(e)));
    } catch (RuntimeException e) {
      LOG.warn("Falló el intento {} del pedido {}", request.state().attempts(), request.id(), e);
      retryOrFail(request);
    }
  }

  private void retryOrFail(GenerationRequest request) {
    int attempts = request.state().attempts();
    if (policy.isExhausted(attempts)) {
      settled(request, store.fail(request.id(), attempts, GENERATION_FAILED, GENERIC_DETAIL));
    } else {
      settled(
          request,
          store.retryLater(request.id(), attempts, policy.delayAfter(attempts), GENERATION_FAILED));
    }
  }

  // Si no se aplicó, otro intento retomó el pedido y este resultado se
  // descarta.
  private static void settled(GenerationRequest request, boolean applied) {
    if (!applied) {
      LOG.warn(
          "El pedido {} ya no es del intento {}: lo retomó otro intento",
          request.id(),
          request.state().attempts());
    }
  }

  private static String codeOf(RuntimeException e) {
    return e instanceof InsufficientMaterialException ? INSUFFICIENT_MATERIAL : INVALID_REQUEST;
  }

  private static String detailOf(RuntimeException e) {
    String message = e.getMessage();
    if (message == null || message.isBlank()) {
      return GENERIC_DETAIL;
    }
    return message.length() > MAX_DETAIL_CHARS ? message.substring(0, MAX_DETAIL_CHARS) : message;
  }

  private static void putTrace(GenerationRequest.Trace trace) {
    if (trace.requestId() != null) {
      MDC.put("requestId", trace.requestId());
    }
    if (trace.traceparent() != null) {
      MDC.put("traceparent", trace.traceparent());
    }
  }
}
