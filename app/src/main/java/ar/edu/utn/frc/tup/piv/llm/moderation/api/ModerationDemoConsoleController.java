package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationBreakerStatePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationRemoderationQueuePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.DemoModerationClassifiers.DemoProviderState;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config.ModerationRoutingProperties;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence.ModerationDecisionHistoryQuery;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** EP-08 / H07-03 + H07-04: backend de la consola de validación
 * {@code /moderacion}. Existe solo con el perfil {@code demo}, así que no es
 * parte del contrato 1.2.0 y nunca llega a producción: simula la caída de los
 * proveedores (falsos), expone el panel del Round Robin y el historial de
 * decisiones sin texto. Misma identidad que {@code POST /decisions} (scope
 * {@code llm.moderation.decide}). */
@RestController
@Profile("demo")
public class ModerationDemoConsoleController {

  // X-Request-Id y traceparent: los toma RequestCorrelationFilter (MDC).

  /** Validador de scope M2M, igual que el endpoint de decisiones. */
  private final ModerationGatewayAuthorization authorization;
  /** Interruptor de caída y contador de llamadas de los proveedores falsos. */
  private final DemoProviderState providers;
  /** Resiliencia por proveedor, de donde sale el estado de cada breaker. */
  private final ModerationBreakerStatePort resilience;
  /** Cola de re-moderación, para contar los trabajos pendientes. */
  private final ModerationRemoderationQueuePort queue;
  /** Consulta del historial de decisiones sin texto. */
  private final ModerationDecisionHistoryQuery history;
  /** Modo, orden y timeout por proveedor, tal como los usa el router. */
  private final ModerationRoutingProperties routing;

  /** @param authorizationParam validador de scope M2M
   * @param providersParam estado de los proveedores falsos
   * @param resilienceParam resiliencia por proveedor
   * @param queueParam cola de re-moderación
   * @param historyParam consulta del historial de decisiones
   * @param routingParam modo, orden y timeouts del ruteo */
  public ModerationDemoConsoleController(
      ModerationGatewayAuthorization authorizationParam,
      DemoProviderState providersParam,
      ModerationBreakerStatePort resilienceParam,
      ModerationRemoderationQueuePort queueParam,
      ModerationDecisionHistoryQuery historyParam,
      ModerationRoutingProperties routingParam) {
    this.authorization = authorizationParam;
    this.providers = providersParam;
    this.resilience = resilienceParam;
    this.queue = queueParam;
    this.history = historyParam;
    this.routing = routingParam;
  }

  /** Panel del Round Robin (CA4) más los trabajos esperando en la cola (CA3). No
   * pensado para extensión.
   * @return estado de cada proveedor y de la cola */
  @GetMapping("${app.api.private-path:/api/llm}/moderation/demo/state")
  public ConsoleState state() {
    authorization.requireScope();
    return currentState();
  }

  /** Prende o apaga la caída simulada de un proveedor, o de todos si no viene
   * {@code provider} (casos 6 y 7 de §2.3, CA3); los breakers se abren o se
   * recuperan solos. Proveedor desconocido: 422. No pensado para extensión.
   * @param request si la caída se prende y de qué proveedor
   * @return estado de cada proveedor y de la cola */
  @PutMapping("${app.api.private-path:/api/llm}/moderation/demo/outage")
  public ConsoleState outage(@Valid @RequestBody OutageRequest request) {
    authorization.requireScope();
    String provider = request.provider();
    if (provider != null && !providers.providers().contains(provider)) {
      throw CatalogCodes.unprocessable(
          "Unknown provider '" + provider + "'; expected one of " + providers.providers(),
          "provider", CatalogCodes.VALIDATION_INVALID_VALUE,
          Map.of("allowed", providers.providers()));
    }
    providers.setOutage(provider, request.enabled());
    return currentState();
  }

  /** Últimas decisiones guardadas, la más nueva primero, sin texto de alumnos
   * (CA5). No pensado para extensión.
   * @param limit cantidad máxima de filas
   * @return filas del historial, ya en el formato del contrato */
  @GetMapping("${app.api.private-path:/api/llm}/moderation/demo/decisions")
  public List<DecisionRow> decisions(
      @RequestParam(defaultValue = "20") int limit) {
    authorization.requireScope();
    return history.recent(limit).stream().map(DecisionRow::from).toList();
  }

  /** @return estado actual de proveedores y cola */
  private ConsoleState currentState() {
    List<ProviderState> panel =
        providers.providers().stream()
            .map(
                p ->
                    new ProviderState(
                        p,
                        providers.isDown(p),
                        providers.calls(p),
                        resilience.breakerState(p),
                        routing.getOrder().indexOf(p) + 1,
                        routing.getCallTimeoutMs().get(p)))
            .toList();
    return new ConsoleState(queue.pendingCount(), routing.getMode().name(), panel);
  }

  /** @param enabled si la caída simulada se prende
   * @param provider id del proveedor, o {@code null} para todos */
  public record OutageRequest(
      @NotNull(message = "enabled es obligatorio") Boolean enabled, String provider) { }

  /** @param provider id del proveedor
   * @param down si su caída simulada está prendida
   * @param calls llamadas que le llegaron
   * @param breaker estado de su circuit breaker
   * @param position lugar en el orden de ruteo (1 es el primero), o 0 si no figura
   * @param timeoutMs timeout propio en ms, o null si usa el general */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record ProviderState(
      @JsonProperty("provider") String provider,
      @JsonProperty("down") boolean down,
      @JsonProperty("calls") long calls,
      @JsonProperty("breaker") String breaker,
      @JsonProperty("position") int position,
      @JsonProperty("timeout_ms") Long timeoutMs) { }

  /** @param queuePending trabajos esperando en la cola de re-moderación
   * @param routingMode PRIORITY o ROUND_ROBIN
   * @param providers estado de cada proveedor */
  public record ConsoleState(
      @JsonProperty("queue_pending") long queuePending,
      @JsonProperty("routing_mode") String routingMode,
      @JsonProperty("providers") List<ProviderState> providers) { }

  /** Fila del historial tal como sale al cable: no expone el tipo de persistencia.
   * @param id id de la fila
   * @param idempotencyKey clave de idempotencia del mensaje
   * @param verdict decisión, severidad, proveedor y latencia
   * @param supersedesId id del PENDING que reemplaza, o null
   * @param createdAt momento en que se guardó */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record DecisionRow(
      @JsonProperty("id") UUID id,
      @JsonProperty("idempotency_key") String idempotencyKey,
      @JsonUnwrapped DecisionVerdict verdict,
      @JsonProperty("supersedes_id") UUID supersedesId,
      @JsonProperty("created_at") Instant createdAt) {

    /** @param row fila de la consulta del historial
     * @return la misma fila como DTO del cable */
    static DecisionRow from(ModerationDecisionHistoryQuery.Row row) {
      var verdict = row.verdict();
      return new DecisionRow(
          row.id(),
          row.idempotencyKey(),
          new DecisionVerdict(
              verdict.decision(),
              ModerationSeverity.toWire(verdict.severity()),
              verdict.category(),
              verdict.classifierUsed(),
              verdict.latencyMs()),
          row.supersedesId(),
          row.createdAt());
    }
  }

  /** @param decision ALLOW, BLOCK o PENDING
   * @param severity LOW/MEDIUM/HIGH (el cable), o null
   * @param category categoría pública del bloqueo, o null
   * @param classifierUsed proveedor que decidió
   * @param latencyMs latencia, en ms */
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record DecisionVerdict(
      @JsonProperty("decision") String decision,
      @JsonProperty("severity") String severity,
      @JsonProperty("category") String category,
      @JsonProperty("classifier_used") String classifierUsed,
      @JsonProperty("latency_ms") long latencyMs) { }
}
