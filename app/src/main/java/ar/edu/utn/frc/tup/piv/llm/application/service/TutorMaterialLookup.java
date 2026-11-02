package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.TutorRagContextPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Capa 3 del tutor (US #4369, tarea #4398): busca material del curso del
 * pedido mientras corre el clasificador de intención. Nunca frena al tutor:
 * apagada, sin respaldo, con error o fuera de plazo devuelve una lista vacía y
 * el tutor responde sin material. El filtro por curso lo hace el servidor. */
@Component
public class TutorMaterialLookup {
  /** Fragmentos que entran al prompt, como máximo. */
  static final int MAX_FRAGMENTS = 3;
  /** Caracteres de cada fragmento que entran al prompt, como máximo. */
  static final int MAX_FRAGMENT_CHARS = 1200;
  /** Logger de las búsquedas que fallaron o no llegaron a tiempo. */
  private static final Logger LOG = LoggerFactory.getLogger(TutorMaterialLookup.class);
  /** Búsqueda que no se hizo: no hay nada que esperar. */
  private static final Pending NOTHING =
      new Pending(CompletableFuture.completedFuture(Result.SKIPPED), 0L, null, 0L);

  /** Recuperación por cohorte con la política de respaldo vigente. */
  private final TutorRagContextPort rag;
  /** Si la capa está activa. */
  private final boolean enabled;
  /** Plazo de la búsqueda, contado desde que se lanza. */
  private final Duration timeout;
  /** Hilos de las búsquedas: una por pedido, en paralelo con el clasificador. */
  private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

  /** @param ragParam recuperación por cohorte
   * @param enabledParam si el tutor busca material del curso
   * @param timeoutMs plazo de la búsqueda en milisegundos */
  @Autowired
  public TutorMaterialLookup(
      TutorRagContextPort ragParam,
      @Value("${llm.tutor.retrieval.enabled:false}") boolean enabledParam,
      @Value("${llm.tutor.retrieval.timeout-ms:800}") long timeoutMs) {
    if (timeoutMs <= 0) {
      throw new IllegalArgumentException("llm.tutor.retrieval.timeout-ms debe ser mayor que cero");
    }
    this.rag = ragParam;
    this.enabled = enabledParam;
    this.timeout = Duration.ofMillis(timeoutMs);
  }

  /** @return una capa apagada, para quien arma el tutor sin búsqueda */
  public static TutorMaterialLookup disabled() {
    return new TutorMaterialLookup(null, false, 1L);
  }

  /** @param lookup capa inyectada, o {@code null}
   * @return la misma, o una apagada si no se inyectó ninguna */
  public static TutorMaterialLookup orDisabled(TutorMaterialLookup lookup) {
    return lookup == null ? disabled() : lookup;
  }

  /** Lanza la búsqueda sin esperarla.
   * @param courseCohortId curso del pedido; sin curso no se busca
   * @param question mensaje del alumno
   * @param attribution a quién se atribuye la llamada de IA de la búsqueda
   * @return la búsqueda en curso, para esperarla con {@link Pending#await} */
  public Pending start(UUID courseCohortId, String question, AiCallAttribution attribution) {
    return start(courseCohortId, null, question, attribution);
  }

  /** Lanza la búsqueda con acotamiento opcional por sección de unidad (HU 11990).
   * @param courseCohortId curso del pedido; sin curso no se busca
   * @param courseSectionId sección del curso donde está el desafío, o {@code null}
   * @param question mensaje del alumno
   * @param attribution a quién se atribuye la llamada de IA de la búsqueda
   * @return la búsqueda en curso, para esperarla con {@link Pending#await} */
  public Pending start(
      UUID courseCohortId,
      UUID courseSectionId,
      String question,
      AiCallAttribution attribution) {
    return start(courseCohortId, courseSectionId, question, attribution, null);
  }

  // La selección ya fue resuelta en el hilo del pedido.
  final Pending start(UUID courseCohortId, UUID courseSectionId, String question,
      AiCallAttribution attribution, Set<UUID> selected) {
    if (!enabled || courseCohortId == null) {
      return NOTHING;
    }
    Map<String, String> logContext = MDC.getCopyOfContextMap();
    long deadline = System.nanoTime() + timeout.toNanos();
    var work =
        AiCallScope.propagate(
            () -> search(courseCohortId, courseSectionId, question, attribution, logContext, selected, deadline));
    return new Pending(
        CompletableFuture.supplyAsync(
            work, executor),
        deadline,
        courseCohortId,
        timeout.toMillis());
  }

  /** @return si el flujo puede vectorizar material */
  public boolean isEnabled() {
    return enabled;
  }

  // Corre en otro hilo: la atribución y la correlación del log no se heredan.
  private Result search(
      UUID courseCohortId,
      UUID courseSectionId,
      String question,
      AiCallAttribution attribution,
      Map<String, String> logContext, Set<UUID> selected, long deadline) {
    if (logContext != null) {
      MDC.setContextMap(logContext);
    }
    try {
      var context =
          AiCallScope.with(
              attribution,
              () ->
                  selected != null ? rag.contextFor(courseCohortId, question, selected)
                      : courseSectionId == null
                      ? rag.contextFor(courseCohortId, question)
                      : rag.contextFor(courseCohortId, courseSectionId, question));
      List<String> fragments =
          context.fragments().stream()
              .limit(MAX_FRAGMENTS)
              .map(chunk -> clip(chunk.content().text()))
              .filter(text -> !text.isBlank())
              .toList();
      Result result = !fragments.isEmpty() ? new Result(Outcome.USED, fragments)
          : context.materialFound() ? Result.INSUFFICIENT : Result.NO_MATERIAL;
      var best = Stream.concat(context.fragments().stream(), context.nearby().stream())
          .mapToDouble(chunk -> chunk.similarityScore()).filter(score -> !Double.isNaN(score)).max();
      var documentIds = context.fragments().stream().limit(MAX_FRAGMENTS)
          .filter(chunk -> !clip(chunk.content().text()).isBlank())
          .map(chunk -> chunk.documentId()).distinct().toList();
      LOG.info("Búsqueda de material del tutor [curso={}, seccion_presente={}, resultado={}, "
              + "mejor_similitud={}, documentos={}, fuera_de_plazo={}]",
          courseCohortId, courseSectionId != null, result.outcome(),
          best.isPresent() ? Double.toString(best.getAsDouble()) : "no disponible",
          documentIds, System.nanoTime() - deadline >= 0);
      return result;
    } catch (RuntimeException failure) {
      // Solo el tipo: el mensaje de un proveedor puede citar la consulta.
      LOG.warn(
          "Búsqueda de material del tutor fallida [curso={}, motivo={}]",
          courseCohortId,
          failure.getClass().getSimpleName());
      return Result.FAILED;
    } finally {
      MDC.clear();
    }
  }

  private static String clip(String text) {
    if (text == null) {
      return "";
    }
    return text.length() <= MAX_FRAGMENT_CHARS ? text : text.substring(0, MAX_FRAGMENT_CHARS);
  }

  /** Cómo terminó una búsqueda, para las métricas. */
  public enum Outcome {
    /** La capa está apagada o el pedido no trae curso. */
    SKIPPED,
    /** Hubo material con respaldo y entró al prompt. */
    USED,
    /** La búsqueda no trajo ningún fragmento de la cohorte: no tiene material
     * activo, el id de cohorte no es el del material, o falló el embedding. */
    NO_MATERIAL,
    /** Hay material de la cohorte, pero no alcanza el respaldo para la pregunta. */
    INSUFFICIENT,
    /** La búsqueda no terminó dentro de su plazo. */
    TIMEOUT,
    /** La búsqueda falló. */
    FAILED;

    /** @return el valor de la etiqueta en la métrica */
    public String tag() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /** @param outcome cómo terminó la búsqueda
   * @param fragments texto de los fragmentos que entran al prompt */
  public record Result(Outcome outcome, List<String> fragments) {
    /** La capa no buscó. */
    static final Result SKIPPED = new Result(Outcome.SKIPPED, List.of());
    /** Sin ningún fragmento de la cohorte. */
    static final Result NO_MATERIAL = new Result(Outcome.NO_MATERIAL, List.of());
    /** Con material, pero sin respaldo suficiente. */
    static final Result INSUFFICIENT = new Result(Outcome.INSUFFICIENT, List.of());
    /** Fuera de plazo. */
    static final Result TIMED_OUT = new Result(Outcome.TIMEOUT, List.of());
    /** Con error. */
    static final Result FAILED = new Result(Outcome.FAILED, List.of());

    /** Copia defensiva de los fragmentos. */
    public Result {
      fragments = List.copyOf(fragments);
    }
  }

  /** @param result resultado de la búsqueda
   * @param budget plazo que le queda al modelo después de esperarla */
  public record Awaited(Result result, Duration budget) { }

  /** Una búsqueda lanzada.
   * @param future resultado en curso
   * @param deadlineNanos instante límite, en la escala de {@link System#nanoTime}
   * @param courseCohortId curso de la búsqueda, para el aviso de fuera de plazo
   * @param timeoutMs plazo configurado, para el aviso de fuera de plazo */
  public record Pending(
      CompletableFuture<Result> future, long deadlineNanos, UUID courseCohortId, long timeoutMs) {
    /** Espera la búsqueda y descuenta esa espera del plazo del modelo.
     * @param modelBudget plazo del modelo antes de esperar
     * @return el resultado y el plazo que le queda al modelo, nunca en cero */
    public Awaited awaitWithin(Duration modelBudget) {
      if (future.isDone()) {
        // Nada que esperar (capa apagada o búsqueda ya terminada): el plazo no
        // cambia.
        return new Awaited(await(), modelBudget);
      }
      long start = System.nanoTime();
      Result result = await(Math.min(modelBudget.toNanos(), Math.max(0L, deadlineNanos - start)));
      Duration left = modelBudget.minusNanos(System.nanoTime() - start);
      return new Awaited(result, left.isPositive() ? left : Duration.ofMillis(1));
    }

    /** Espera lo que quede del plazo de la búsqueda, y no más.
     * @return el resultado, o fuera de plazo si no llegó a tiempo */
    public Result await() {
      return await(Math.max(0L, deadlineNanos - System.nanoTime()));
    }

    private Result await(long left) {
      try {
        return future.get(left, TimeUnit.NANOSECONDS);
      } catch (TimeoutException late) {
        // Sin el mensaje del alumno: solo lo que hace falta para ajustar el
        // plazo.
        LOG.warn(
            "Búsqueda de material del tutor fuera de plazo [curso={}, plazo_ms={}]",
            courseCohortId,
            timeoutMs);
        return Result.TIMED_OUT;
      } catch (ExecutionException failed) {
        return Result.FAILED;
      } catch (InterruptedException interrupted) {
        Thread.currentThread().interrupt();
        return Result.FAILED;
      }
    }
  }
}
