package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingConfigurationException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidEmbeddingException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Paralelo a {@link ModelInvocationService} pero para el puerto de
 * vectorización (EP-09): resuelve la función `embedding`, invoca el {@link
 * EmbeddingPort} con timeout y valida la dimensión del vector. No reutiliza
 * `ModelInvocationService` porque ese servicio está atado a texto de salida, no
 * a un vector (ver plan EP-09, §4). */
@Service
public class EmbeddingInvocationService {
  /** Dimensiones esperadas del vector de embedding devuelto. */
  private static final int EXPECTED_DIMENSIONS = 768;

  /** Configuración de la función embedding (deployment asignado, habilitada o
   * no). */
  private final FunctionModelAssignmentPort configs;
  /** Repositorio de deployments, de donde se toma proveedor y modelo. */
  private final ModelDeploymentPort deployments;
  /** Adaptador que efectivamente vectoriza el texto. */
  private final EmbeddingPort adapter;
  /** Decorador de presupuesto/breaker/timeout/reintentos/uso del AI Gateway. */
  private final GatewayExecutor executor;
  /** Política de la organización; sin ella decide solo la configuración. */
  private FunctionAvailabilityResolver availability =
      FunctionAvailabilityResolver.ORGANIZATION_ONLY;

  /** @param configsParam configuración de la función embedding
   * @param deploymentsParam repositorio de deployments de modelo
   * @param adapterParam adaptador de vectorización
   * @param executorParam decorador del AI Gateway */
  @org.springframework.beans.factory.annotation.Autowired
  public EmbeddingInvocationService(
      FunctionModelAssignmentPort configsParam,
      ModelDeploymentPort deploymentsParam,
      EmbeddingPort adapterParam,
      GatewayExecutor executorParam) {
    this.configs = configsParam;
    this.deployments = deploymentsParam;
    this.adapter = adapterParam;
    this.executor = executorParam;
  }

  /** Sin reintentos, breaker ni presupuesto: comportamiento previo a EP-02·H03.
   * @param configsParam configuración de la función embedding
   * @param deploymentsParam repositorio de deployments de modelo
   * @param adapterParam adaptador de vectorización */
  public EmbeddingInvocationService(
      FunctionModelAssignmentPort configsParam,
      ModelDeploymentPort deploymentsParam,
      EmbeddingPort adapterParam) {
    this(configsParam, deploymentsParam, adapterParam, GatewayExecutor.disabled());
  }

  /** Vectoriza un único texto donde el resultado es indispensable (ej. la
   * pregunta del alumno antes de buscar contexto) — nunca devuelve un vector
   * nulo o de otra dimensión.
   * @param text texto a vectorizar
   * @param timeout timeout de la invocación al adaptador
   * @return resultado con el vector ya validado */
  public EmbeddingResult embed(String text, Duration timeout) {
    return embed(text, timeout, AiCallScope.current());
  }

  /** Como {@link #embed(String, Duration)}, pero la llamada queda en el
   * registro con su dominio, curso y usuario (y cuenta para la bolsa del curso).
   * @param text texto a vectorizar
   * @param timeout timeout de la invocación al adaptador
   * @param attribution dominio, curso y usuario de la llamada
   * @return resultado con el vector ya validado */
  public EmbeddingResult embed(String text, Duration timeout, AiCallAttribution attribution) {
    return embed(text, timeout, attribution, null, ModelFunction.EMBEDDING);
  }

  // Como embed con atribución, dentro del plazo de una operación que encadena
  // varias llamadas (ver GatewayExecutor#run(Spec, OperationDeadline)) y con el
  // presupuesto de quien llama: el modelo sigue siendo el de embedding.
  /** @param text texto a vectorizar
   * @param timeout timeout de cada intento
   * @param attribution dominio, curso y usuario de la llamada
   * @param deadline tiempo restante de la operación, o {@code null} si no hay
   * @param budget función del Gateway en cuyo presupuesto cuenta la llamada
   * @return resultado con el vector ya validado */
  public EmbeddingResult embed(String text, Duration timeout, AiCallAttribution attribution,
      OperationDeadline deadline, ModelFunction budget) {
    Objects.requireNonNull(budget, "budget: falta la función de presupuesto de la llamada");
    var config = requireEnabled(null);
    return run(
        config,
        GatewayUsageLog.estimateTokens(text),
        new Window(timeout, deadline, budget),
        resolveAttribution(attribution),
        () -> adapter.embedQuery(config, text),
        result -> reportedUsage(result == null ? 0 : result.inputTokens()),
        this::validate);
  }

  /** Mide con el modelo del curso y conserva la atribución del llamador
   * (benchmark de plataforma), sin imputarle la bolsa (ADR-027).
   * @param courseCohortId cohorte cuyo modelo de embedding se usa
   * @param text texto a vectorizar
   * @param timeout timeout de la invocación al adaptador
   * @return resultado con el vector ya validado */
  public EmbeddingResult embedWithCourseModel(UUID courseCohortId, String text, Duration timeout) {
    Objects.requireNonNull(courseCohortId, "courseCohortId: falta la cohorte del modelo");
    var config = requireEnabled(courseCohortId);
    return run(
        config,
        GatewayUsageLog.estimateTokens(text),
        new Window(timeout, null, ModelFunction.EMBEDDING),
        resolveAttribution(AiCallScope.current()),
        () -> adapter.embedQuery(config, text),
        result -> reportedUsage(result == null ? 0 : result.inputTokens()),
        this::validate);
  }

  /** Vectoriza un lote (ej. los chunks de un PDF recién indexado). A diferencia
   * de {@link #embed}, tolera vectores individuales nulos dentro del lote —
   * mismo criterio que `EmbeddingService.computeEmbeddings` en la demo: un.
   * @param texts textos a vectorizar en lote
   * @param timeout timeout de la invocación al adaptador
   * @return un resultado por texto, en el mismo orden (posiblemente */
  public List<EmbeddingResult> embedBatch(List<String> texts, Duration timeout) {
    return embedBatch(texts, timeout, AiCallScope.current());
  }

  /** Como {@link #embedBatch(List, Duration)}, pero el lote queda en el
   * registro con su dominio, curso y usuario (y cuenta para la bolsa del curso).
   * @param texts textos a vectorizar en lote
   * @param timeout timeout de la invocación al adaptador
   * @param attribution dominio, curso y usuario de la llamada
   * @return un resultado por texto, en el mismo orden */
  public List<EmbeddingResult> embedBatch(
      List<String> texts, Duration timeout, AiCallAttribution attribution) {
    return embedBatch(texts, timeout, attribution, null, ModelFunction.EMBEDDING);
  }

  // Como embedBatch con atribución, dentro del plazo de una operación que
  // encadena varias llamadas y con el presupuesto de quien llama.
  /** @param texts textos a vectorizar en lote
   * @param timeout timeout de cada intento
   * @param attribution dominio, curso y usuario de la llamada
   * @param deadline tiempo restante de la operación, o {@code null} si no hay
   * @param budget función del Gateway en cuyo presupuesto cuenta la llamada
   * @return un resultado por texto, en el mismo orden */
  public List<EmbeddingResult> embedBatch(List<String> texts, Duration timeout,
      AiCallAttribution attribution, OperationDeadline deadline, ModelFunction budget) {
    Objects.requireNonNull(budget, "budget: falta la función de presupuesto de la llamada");
    if (texts == null || texts.isEmpty()) {
      return List.of();
    }
    var config = requireEnabled(null);
    int tokens = texts.stream().mapToInt(GatewayUsageLog::estimateTokens).sum();
    return run(
        config,
        tokens,
        new Window(timeout, deadline, budget),
        resolveAttribution(attribution),
        () -> adapter.embedDocuments(config, texts),
        batch ->
            reportedUsage(
                batch == null
                    ? 0
                    : batch.stream()
                        .filter(Objects::nonNull)
                        .mapToInt(EmbeddingResult::inputTokens)
                        .sum()),
        this::validateBatch);
  }

  /** @param policiesParam política por función de la organización del curso */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setPolicies(FunctionPolicyContext policiesParam) {
    this.availability = new FunctionAvailabilityResolver(null, policiesParam);
  }

  /** Desde la V26 la asignación guarda el despliegue; proveedor y modelo salen
   * de ahí.
   * @param courseOverride cohorte cuyo modelo se resuelve, o {@code null} para
   *     usar el alcance de la llamada
   * @return el deployment asignado y habilitado para la función embedding */
  private ModelDeploymentSummary requireEnabled(UUID courseOverride) {
    // EMBEDDING aún no admite key personal: decide la política y la organización.
    // Si no hay servicio (política OFF o sin modelo) el RAG sigue en léxico.
    var config = availability.decide(
        FunctionAvailabilityResolver.query(ModelFunction.EMBEDDING, null, () -> configurationFor(courseOverride)))
        .configOrThrow("La función embedding no tiene modelo asignado",
            "La función embedding está deshabilitada", EmbeddingConfigurationException::new);
    return deployments
        .byId(config.modelDeploymentId())
        .orElseThrow(
            () -> new EmbeddingConfigurationException(
                "El despliegue asignado a embedding ya no existe"));
  }

  // ADR-027: el modelo del curso de la llamada; si no lo personalizó, el
  // global.
  // El override permite resolver el modelo de un curso sin cambiar la
  // atribución
  // del registro (benchmark de plataforma).
  private Optional<FunctionModelConfiguration> configurationFor(UUID courseOverride) {
    var course = courseOverride != null ? courseOverride : AiCallScope.current().courseCohortId();
    return course == null ? configs.findConfiguration(ModelFunction.EMBEDDING)
        : configs.findConfiguration(ModelFunction.EMBEDDING, course)
            .or(() -> configs.findConfiguration(ModelFunction.EMBEDDING));
  }

  /** Resuelve la atribución efectiva: si es nula o NONE, toma el alcance actual.
   * @param attribution atribución recibida
   * @return atribución efectiva */
  private static AiCallAttribution resolveAttribution(AiCallAttribution attribution) {
    if (attribution == null || AiCallAttribution.NONE.equals(attribution)) {
      return AiCallScope.current();
    }
    return attribution;
  }

  // Espera de cada intento, plazo de la operación (si lo hay) y función en
  // cuyo presupuesto cuenta la llamada.
  private record Window(Duration timeout, OperationDeadline deadline, ModelFunction budget) { }

  private <T> T run(
      ModelDeploymentSummary config,
      int tokens,
      Window window,
      AiCallAttribution attribution,
      java.util.function.Supplier<T> call,
      java.util.function.Function<T, int[]> usage,
      java.util.function.Consumer<T> validator) {
    GatewayExecutor.Spec<T> spec =
        new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(window.budget(), config.provider(), config.modelId(),
                deployments.credentialOf(config.id()).orElse(null)),
            new GatewayExecutor.Execution<>(
                tokens, window.timeout(), new GatewayExecutor.Callbacks<>(call, usage, validator)),
            new GatewayExecutor.FailurePolicy(
                timeoutMessage(window),
                "Fallo al invocar el adaptador de embeddings",
                EmbeddingTimeoutException::new,
                true),
            // Sin atribución explícita vale la del alcance del llamador,
            // como en el modo durable.
            AiCallAttribution.NONE.equals(attribution) ? AiCallScope.current() : attribution);
    return executor.run(spec, window.deadline());
  }

  // Con plazo, el intento pudo cortarse antes de su timeout: el mensaje no lo
  // atribuye al timeout configurado.
  private static String timeoutMessage(Window window) {
    String configured = window.timeout().toMillis() + "ms";
    return window.deadline() == null
        ? "El adaptador de embeddings superó el timeout de " + configured
        : "El adaptador de embeddings superó el tiempo disponible (tope por intento: "
            + configured + ", dentro del plazo de la operación)";
  }

  /** Un vector nulo o vacío dentro del lote es un chunk que no se pudo
   * vectorizar (se tolera, ver {@link #embedBatch}); uno de otra dimensión es
   * un modelo mal configurado y corta todo el lote antes de persistirlo, igual
   * que uno con componentes no finitos.
   * @param batch resultados de vectorización que se validan antes de persistir */
  private void validateBatch(List<EmbeddingResult> batch) {
    if (batch == null) {
      throw new InvalidEmbeddingException("El adaptador de embeddings devolvió un lote nulo");
    }
    for (EmbeddingResult result : batch) {
      if (result == null || result.vector() == null || result.vector().length == 0) {
        continue;
      }
      if (result.vector().length != EXPECTED_DIMENSIONS) {
        throw new InvalidEmbeddingException(
            "Un vector del lote tiene "
                + result.vector().length
                + " dimensiones, se esperaban "
                + EXPECTED_DIMENSIONS);
      }
      requireFinite(result);
    }
  }

  /** Tokens reales para el panel de costos y cuotas (#3951): los que informó el
   * proveedor; si no informa ({@code 0}), el Gateway usa la estimación.
   * @param reportedInputTokens tokens de entrada informados por el proveedor
   * @return {@code {entrada, salida}} o {@code null} para usar la estimación */
  private static int[] reportedUsage(int reportedInputTokens) {
    return reportedInputTokens > 0 ? new int[] {reportedInputTokens, 0} : null;
  }

  private void validate(EmbeddingResult result) {
    if (result == null || result.vector() == null) {
      throw new InvalidEmbeddingException("El adaptador de embeddings devolvió un vector vacío");
    }
    if (result.vector().length != EXPECTED_DIMENSIONS) {
      throw new InvalidEmbeddingException(
          "El vector tiene "
              + result.vector().length
              + " dimensiones, se esperaban "
              + EXPECTED_DIMENSIONS);
    }
    requireFinite(result);
  }

  // Un NaN o un Infinito entra a pgvector y contamina la búsqueda por similitud
  // sin error visible: se rechaza como vector inválido (queda FAILED
  // reintentable y el chunk vuelve a la cola de reindexado).
  /** @param result resultado ya validado en dimensión */
  private static void requireFinite(EmbeddingResult result) {
    for (float value : result.vector()) {
      if (!Float.isFinite(value)) {
        throw new InvalidEmbeddingException(
            "El vector contiene componentes no finitos (NaN o infinito)");
      }
    }
  }
}
