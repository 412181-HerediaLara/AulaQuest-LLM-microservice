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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.PersonalKeyUse;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Service;

/** Paralelo a {@link ModelInvocationService} pero para el puerto de
 * vectorización (EP-09): resuelve la función `embedding`, invoca el {@link
 * EmbeddingPort} con timeout y valida la dimensión del vector. No reutiliza
 * `ModelInvocationService` porque ese servicio está atado a texto de salida, no
 * a un vector (ver plan EP-09, §4). */
@Service
public class EmbeddingInvocationService {
  /** Dimensiones esperadas del vector de embedding devuelto. */
  static final int EXPECTED_DIMENSIONS = 768;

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
  /** Key personal del docente para los embeddings del curso, o {@code null}. */
  private PersonalKeyRouting personalKeys;
  /** Política de la organización, o {@code null}. */
  private FunctionPolicyContext policies;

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
    var target = KeyFallback.resolve(availability, deployments, personalKeys, () -> configurationFor(null));
    var config = target.deployment();
    return run(
        target,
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
        Target.organization(config, deployments.credentialOf(config.id()).orElse(null)),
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
    var target = KeyFallback.resolve(availability, deployments, personalKeys, () -> configurationFor(null));
    var config = target.deployment();
    int tokens = texts.stream().mapToInt(GatewayUsageLog::estimateTokens).sum();
    return run(
        target,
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
    this.policies = policiesParam;
    this.availability = new FunctionAvailabilityResolver(personalKeys, policies);
  }

  /** @param personalKeysParam key personal que el docente activó para los
   *     embeddings del curso */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setPersonalKeys(PersonalKeyRouting personalKeysParam) {
    this.personalKeys = personalKeysParam;
    this.availability = new FunctionAvailabilityResolver(personalKeys, policies);
  }

  /** Prueba un modelo de embeddings con la key de su despliegue para saber
   * cuántas dimensiones devuelve (la key docente exige las del índice).
   * @param deployment modelo de embeddings a probar
   * @param timeout espera de la prueba
   * @return dimensiones del vector que devolvió
   * @throws RuntimeException si el proveedor no responde */
  int probeDimensions(ModelDeploymentSummary deployment, Duration timeout) {
    return KeyFallback.probe(adapter, deployment, timeout);
  }

  /** Cuándo una key de embeddings caída deja al RAG en léxico. */
  private static final class KeyFallback {
    static int probe(EmbeddingPort adapter, ModelDeploymentSummary deployment, Duration timeout) {
      return CompletableFuture.supplyAsync(() -> adapter.embedQuery(deployment, "dimension probe"))
          .orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS).join().vector().length;
    }

    // Con key del docente sale por ella; sin key usable, por la organización.
    static Target resolve(FunctionAvailabilityResolver availability, ModelDeploymentPort deployments,
        PersonalKeyRouting personalKeys, Supplier<Optional<FunctionModelConfiguration>> organizationConfig) {
      var decision = availability.decide(FunctionAvailabilityResolver.query(
          ModelFunction.EMBEDDING, PersonalKeyUse.EMBEDDING, organizationConfig));
      var personal = decision.personalOrNull();
      if (personal != null) {
        return new Target(personal.deployment(), personal.credentialId(), true);
      }
      var summary = organizationModel(decision, deployments, personalKeys);
      return Target.organization(summary, deployments.credentialOf(summary.id()).orElse(null));
    }

    // Sin key usable sirve la organización, pero si el índice está atado al
    // modelo de la key del docente solo con ese mismo modelo: un vector de
    // otro modelo no es comparable con el índice (DEGRADED, RAG léxico).
    private static ModelDeploymentSummary organizationModel(FunctionAvailabilityResolver.Decision decision,
        ModelDeploymentPort deployments, PersonalKeyRouting personalKeys) {
      if (decision.status() != FunctionAvailabilityResolver.Status.AVAILABLE && keyDown(decision.reason())) {
        throw new ProviderUnavailableException("La key de embeddings del curso no está disponible");
      }
      var config = decision.configOrThrow("La función embedding no tiene modelo asignado",
          "La función embedding está deshabilitada", EmbeddingConfigurationException::new);
      var summary = deployments.byId(config.modelDeploymentId()).orElseThrow(
          () -> new EmbeddingConfigurationException("El despliegue asignado a embedding ya no existe"));
      requireIndexModel(personalKeys, summary);
      return summary;
    }

    private static boolean keyDown(FunctionAvailabilityResolver.Reason reason) {
      return reason == FunctionAvailabilityResolver.Reason.KEY_SUSPENDED
          || reason == FunctionAvailabilityResolver.Reason.KEY_NO_BALANCE
          || reason == FunctionAvailabilityResolver.Reason.FALLBACK_CAP;
    }

    private static void requireIndexModel(PersonalKeyRouting personalKeys, ModelDeploymentSummary organizationModel) {
      if (personalKeys == null) {
        return;
      }
      var held = personalKeys.inspect(PersonalKeyUse.EMBEDDING, AiCallScope.current());
      if (held.present() && !sameProviderModel(held.model().deployment(), organizationModel)) {
        throw new ProviderUnavailableException(
            "La key de embeddings del curso no está disponible y la organización usa otro modelo");
      }
    }

    private static boolean sameProviderModel(ModelDeploymentSummary left, ModelDeploymentSummary right) {
      return left.provider().equalsIgnoreCase(right.provider()) && left.modelId().equals(right.modelId());
    }
  }

  // Modelo, key y si es la del docente. Con la del docente la llamada va con
  // la función EMBEDDING: la key personal solo se admite en la suya y sus
  // llamadas no cuentan en el presupuesto de la plataforma.
  private record Target(ModelDeploymentSummary deployment, UUID credentialId, boolean personal) {
    static Target organization(ModelDeploymentSummary deployment, UUID credentialId) {
      return new Target(deployment, credentialId, false);
    }
  }

  /** Desde la V26 la asignación guarda el despliegue; proveedor y modelo salen
   * de ahí.
   * @param courseOverride cohorte cuyo modelo se resuelve, o {@code null} para
   *     usar el alcance de la llamada
   * @return el deployment asignado y habilitado para la función embedding */
  private ModelDeploymentSummary requireEnabled(UUID courseOverride) {
    // Solo la organización (benchmark por curso).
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
  private record Window(Duration timeout, OperationDeadline deadline, ModelFunction budget) {
    // Con plazo, el intento pudo cortarse antes de su timeout: el mensaje no
    // lo atribuye al timeout configurado.
    String timeoutMessage() {
      String configured = timeout.toMillis() + "ms";
      return deadline == null
          ? "El adaptador de embeddings superó el timeout de " + configured
          : "El adaptador de embeddings superó el tiempo disponible (tope por intento: "
              + configured + ", dentro del plazo de la operación)";
    }
  }

  private <T> T run(
      Target resolved,
      int tokens,
      Window window,
      AiCallAttribution attribution,
      Supplier<T> call,
      java.util.function.Function<T, int[]> usage,
      java.util.function.Consumer<T> validator) {
    GatewayExecutor.Spec<T> spec =
        new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(resolved.personal() ? ModelFunction.EMBEDDING : window.budget(),
                resolved.deployment().provider(), resolved.deployment().modelId(), resolved.credentialId()),
            new GatewayExecutor.Execution<>(
                tokens, window.timeout(), new GatewayExecutor.Callbacks<>(call, usage, validator)),
            new GatewayExecutor.FailurePolicy(
                window.timeoutMessage(),
                "Fallo al invocar el adaptador de embeddings",
                EmbeddingTimeoutException::new,
                true),
            // Sin atribución explícita vale la del alcance del llamador,
            // como en el modo durable.
            AiCallAttribution.NONE.equals(attribution) ? AiCallScope.current() : attribution);
    return executor.run(spec, window.deadline());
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
