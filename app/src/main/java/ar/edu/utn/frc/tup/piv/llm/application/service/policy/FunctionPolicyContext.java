package ar.edu.utn.frc.tup.piv.llm.application.service.policy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackSpendPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.PersonalKeyOrganization;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Lo que el resolver necesita de afuera para aplicar la política: la de la
 * organización del curso, el ledger del respaldo y el reloj. Es el colaborador
 * que {@code PersonalKeyRouting} recibe, para que los consumidores del
 * resolver sigan creándolo igual. */
@Component
public class FunctionPolicyContext {
  /** Políticas guardadas por organización y función. */
  private final FunctionPolicyPort policies;
  /** Organización de cada curso (la misma regla que las keys personales). */
  private final PersonalKeyOrganization organizations;
  /** Ledger del tope de respaldo. */
  private final FallbackSpendPort spend;
  /** Despliegues, para comparar {@code provider:model}. */
  private final ModelDeploymentPort deployments;
  /** Reloj, para la vigencia de los cambios pendientes. */
  private final Clock clock;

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
