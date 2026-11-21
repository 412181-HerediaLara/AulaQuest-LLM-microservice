package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherNoticePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceOutcomeUnknownException;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallCostCalculator;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingReasonScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.ProviderCostQuotes;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver.Source;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.RoutingReason;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Lo que el resolver necesita de afuera para aplicar la política: la de la
 * organización del curso, el ledger del respaldo y el reloj. Es el colaborador
 * que {@code PersonalKeyRouting} recibe, para que los consumidores del
 * resolver sigan creándolo igual. */
@Component
public class FunctionPolicyContext {
  /** Logger del contexto de política. */
  private static final Logger LOG = LoggerFactory.getLogger(FunctionPolicyContext.class);
  /** Políticas guardadas por organización y función. */
  private final FunctionPolicyPort policies;
  /** Organización de cada curso (la misma regla que las keys personales). */
  private final PersonalKeyOrganization organizations;
  /** Ledger del tope de respaldo. */
  private final FallbackSpendPort spend;
  /** Despliegues, para comparar {@code provider:model}. */
  private final ModelDeploymentPort deployments;
  /** Calculadora del costo real de una llamada, o {@code null}. */
  private AiCallCostCalculator costs;
  /** Cotizador del costo máximo de una llamada, o {@code null}. */
  private ProviderCostQuotes quotes;
  /** Reloj, para la vigencia de los cambios pendientes. */
  private final Clock clock;
  /** Avisos in-app del respaldo, o {@code null}. */
  private TeacherNoticePort notices;

  /** @param policiesParam políticas por organización y función
   * @param organizationsParam organización de cada curso
   * @param spendParam ledger del tope de respaldo
   * @param deploymentsParam despliegues de modelo
   * @param clockParam reloj */
  public FunctionPolicyContext(FunctionPolicyPort policiesParam, PersonalKeyOrganization organizationsParam,
      FallbackSpendPort spendParam, ModelDeploymentPort deploymentsParam, Clock clockParam) {
    this.policies = policiesParam;
    this.organizations = organizationsParam;
    this.spend = spendParam;
    this.deployments = deploymentsParam;
    this.clock = clockParam;
  }

  /** @param noticesParam avisos in-app del respaldo (adenda §6.5 y §6.6) */
  @Autowired(required = false)
  void setNotices(TeacherNoticePort noticesParam) {
    this.notices = noticesParam;
  }

  /** @param costsParam calculadora del costo real de una llamada */
  @Autowired(required = false)
  void setCosts(AiCallCostCalculator costsParam) {
    this.costs = costsParam;
  }

  /** @param quotesParam cotizador, para estimar lo que reserva el respaldo */
  @Autowired(required = false)
  void setQuotes(ProviderCostQuotes quotesParam) {
    this.quotes = quotesParam;
  }

  /** @param <T> respuesta
   * @param decision decisión que mandó salir por la organización
   * @param deploymentId modelo con el que se llama
   * @param call la llamada
   * @param cost costo real de la respuesta
   * @return la respuesta, con el respaldo con tope reservado y ajustado */
  public <T> T underOrganization(Decision decision, UUID deploymentId,
      Supplier<T> call, Function<T, BigDecimal> cost) {
    // Respaldo con tope: reserva antes de salir y ajusta al costo real; si la
    // llamada no generó libera, y ante un timeout o la duda cobra lo reservado.
    // Con la key del docente primero, salir por la organización es respaldo.
    var reason = decision.primary() == Source.PERSONAL
        ? RoutingReason.ORG_FALLBACK : decision.routingReason();
    var cap = reason == RoutingReason.ORG_FALLBACK ? decision.cap() : null;
    if (cap == null || cap.usd() == null) {
      if (reason == null) {
        return call.get();
      }
      T result = RoutingReasonScope.with(reason, call);
      announceFallbackUsed(cap);
      return result;
    }
    BigDecimal reserved = estimate(deploymentId);
    if (!spend.reserve(cap.key(), cap.usd(), reserved)) {
      announce(n -> n.fallbackCapReached(cap.key(), cap.usd()));
      throw FunctionUnavailableException.fallbackCapReached(cap.reopens());
    }
    T result;
    try {
      result = RoutingReasonScope.with(RoutingReason.ORG_FALLBACK, call);
      spend.settle(cap.key(), reserved, cost.apply(result));
    } catch (ModelTimeoutException | InferenceOutcomeUnknownException | InvalidModelResponseException unsure) {
      // Una respuesta que no pasó la validación igual la facturó el proveedor.
      spend.settle(cap.key(), reserved, reserved);
      throw unsure;
    } catch (RuntimeException failure) {
      spend.release(cap.key(), reserved);
      throw failure;
    }
    announceFallbackUsed(cap);
    return result;
  }

  /** Avisa al dueño de la activación que se alcanzó el tope de respaldo (adenda
   * §6.6): un aviso por curso, función y período. No hace nada si la decisión
   * no es un corte por tope.
   * @param decision decisión del resolver */
  public void announceCapReached(Decision decision) {
    var cap = decision.cap();
    if (decision.reason() == FunctionAvailabilityResolver.Reason.FALLBACK_CAP && cap != null && cap.usd() != null) {
      announce(n -> n.fallbackCapReached(cap.key(), cap.usd()));
    }
  }

  // Salió por la organización porque la key del docente no pudo: avisa a su
  // dueño, como máximo una vez por día (adenda §6.5).
  private void announceFallbackUsed(FunctionAvailabilityResolver.FallbackCap cap) {
    if (cap != null) {
      announce(n -> n.fallbackUsed(cap.key()));
    }
  }

  // Un aviso que falla no cambia la respuesta que ya se generó ni el corte.
  private void announce(Consumer<TeacherNoticePort> notice) {
    if (notices == null) {
      return;
    }
    try {
      notice.accept(notices);
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo escribir el aviso del respaldo [tipo={}]", failure.getClass().getSimpleName());
    }
  }

  /** Marca por dónde sale una llamada con la key del docente.
   * @param <T> respuesta
   * @param call la llamada
   * @return la respuesta */
  public static <T> T underPersonal(Supplier<T> call) {
    return RoutingReasonScope.with(RoutingReason.PERSONAL, call);
  }

  /** @param provider proveedor
   * @param model modelo
   * @param inputTokens tokens de entrada
   * @param outputTokens tokens de salida
   * @return costo exacto de una llamada ya hecha, cero sin calculadora */
  public BigDecimal costOf(String provider, String model, int inputTokens,
      int outputTokens) {
    return costs == null ? BigDecimal.ZERO
        : costs.cost(provider, model, inputTokens, outputTokens);
  }

  // Lo máximo que cuesta una llamada; sin cotización no reserva nada.
  private BigDecimal estimate(UUID deploymentId) {
    if (quotes == null || deploymentId == null) {
      return BigDecimal.ZERO;
    }
    try {
      return quotes.candidateMaximum(deploymentId);
    } catch (EconomicFailure unpriced) {
      return BigDecimal.ZERO;
    }
  }

  /** @return ahora */
  public Instant now() {
    return clock.instant();
  }

  /** @param course curso
   * @return su organización; la por defecto si no tiene fila */
  public Optional<UUID> organizationOf(UUID course) {
    return organizations.organizationOfCourse(course);
  }

  /** @param organization organización del curso, o {@code null}
   * @param function función cuya política manda
   * @return la política guardada o, sin fila, la de por defecto */
  public FunctionAvailabilityPolicy policy(UUID organization, ModelFunction function) {
    if (organization == null) {
      return FunctionAvailabilityPolicy.defaultFor(function);
    }
    return policies.find(organization, function)
        .orElseGet(() -> FunctionAvailabilityPolicy.defaultFor(organization, function));
  }

  /** Resuelve la excepción activa del curso antes de la regla organizacional.
   * @param organization organización del curso
   * @param course curso, o {@code null} cuando no hay contexto de curso
   * @param function función cuya política manda
   * @return excepción activa, política de organización o default */
  public FunctionAvailabilityPolicy policy(UUID organization, UUID course, ModelFunction function) {
    return selectedPolicy(organization, course, function).policy();
  }

  record SelectedPolicy(FunctionAvailabilityPolicy policy, boolean course) { }

  final SelectedPolicy selectedPolicy(UUID organization, UUID course, ModelFunction function) {
    if (organization != null && course != null) {
      var coursePolicy = policies.findCourseAt(organization, course, function, now());
      if (coursePolicy.isPresent()) {
        return new SelectedPolicy(coursePolicy.get(), true);
      }
    }
    return new SelectedPolicy(policy(organization, function), false);
  }

  /** @param deploymentId despliegue
   * @return su {@code provider:model}, o vacío si no existe */
  public Optional<String> providerModel(UUID deploymentId) {
    return deployments.byId(deploymentId).map(FunctionPolicyContext::providerModel);
  }

  /** @param deployment despliegue
   * @return {@code provider:model} */
  public static String providerModel(ModelDeploymentSummary deployment) {
    return deployment.provider() + ":" + deployment.modelId();
  }

  /** @param organization organización
   * @param course curso
   * @param policy política cuyo tope se mide
   * @return la clave del ledger en el período de hoy */
  public FallbackSpendPort.Key spendKey(UUID organization, UUID course, FunctionAvailabilityPolicy policy) {
    return new FallbackSpendPort.Key(organization, course, policy.function(),
        periodKey(policy.fallbackCapPeriod(), now()));
  }

  /** @param policy política del respaldo
   * @param key clave del ledger
   * @return si el respaldo tiene lugar: sin tope siempre, con tope si queda saldo */
  public boolean fallbackHasRoom(FunctionAvailabilityPolicy policy, FallbackSpendPort.Key key) {
    return policy.fallbackCapUsd() == null || spend.available(key, policy.fallbackCapUsd()).signum() > 0;
  }

  /** @param period período del tope
   * @return cuándo se libera el tope, o {@code null} si es de toda la vida del curso */
  public Instant periodEnd(FallbackCapPeriod period) {
    LocalDate today = now().atZone(ZoneOffset.UTC).toLocalDate();
    return switch (period) {
      case MONTH -> today.with(TemporalAdjusters.firstDayOfNextMonth()).atStartOfDay(ZoneOffset.UTC).toInstant();
      case WEEK -> today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atStartOfDay(ZoneOffset.UTC).toInstant();
      case COURSE -> null;
    };
  }

  /** @param period período del tope
   * @param at instante
   * @return la clave del período: {@code 2026-11}, {@code 2026-W46} o {@code COURSE} */
  public static String periodKey(FallbackCapPeriod period, Instant at) {
    if (period == null) {
      return FallbackCapPeriod.COURSE.name();
    }
    LocalDate day = at.atZone(ZoneOffset.UTC).toLocalDate();
    return switch (period) {
      case MONTH -> "%d-%02d".formatted(day.getYear(), day.getMonthValue());
      case WEEK -> "%d-W%02d".formatted(day.get(IsoFields.WEEK_BASED_YEAR), day.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
      case COURSE -> FallbackCapPeriod.COURSE.name();
    };
  }
}
