package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.LatencyPercentiles;
import ar.edu.utn.frc.tup.piv.llm.application.model.ModelConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.PeriodConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.ProviderUsage;
import ar.edu.utn.frc.tup.piv.llm.application.model.UserConsumptionPage;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UserQuery;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Lecturas agregadas del registro de llamadas de IA.
 * Todas aplican el filtro comun y resuelven la agregacion en la base. */
public interface AiConsumptionQueryPort {

  /** @param filter rango y cursos sin IA
   * @return llamadas, tokens y costo exacto del rango */
  ConsumptionTotals totals(ConsumptionFilter filter);

  /** @param filter rango y cursos sin IA
   * @return un item por dominio, del que mas cuesta al que menos */
  List<DomainConsumption> byDomain(ConsumptionFilter filter);

  /** @param filter rango y cursos sin IA
   * @param domain dominio consultado
   * @return un item por modelo del dominio, del que mas cuesta al que menos */
  List<ModelConsumption> byModel(ConsumptionFilter filter, AiCallDomain domain);

  /** @param filter rango y cursos sin IA
   * @param domain dominio consultado
   * @return mediana y percentil 95 de la latencia; cero sin llamadas */
  LatencyPercentiles latency(ConsumptionFilter filter, AiCallDomain domain);

  /** @param query rango, agrupacion y dominio opcional
   * @return solo los periodos que tuvieron llamadas, del mas antiguo al mas
   *     nuevo; los periodos vacios los completa quien consulta */
  List<PeriodConsumption> timeseries(TimeseriesQuery query);

  /** @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return el consumo acumulado de cada proveedor que tuvo llamadas, por
   *     clave de proveedor; no depende de un rango de fechas */
  List<ProviderUsage> consumedByProvider(boolean includeNonAi);

  // Saldo aproximado por key: costo de los tokens de cada llamada desde la
  // última corrección. Una llamada guardada sin costo porque el modelo no
  // tenía precio se estima con el primer precio que se cargó para ese modelo.
  /** @param credentialIds keys a leer
   * @param since desde cuándo cuenta cada key; una key ausente cuenta todo
   * @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return el consumo de cada key pedida, por id de key */
  Map<UUID, BigDecimal> consumedByCredentialSince(
      Collection<UUID> credentialIds, Map<UUID, Instant> since, boolean includeNonAi);

  /** @param includeNonAi si cuenta el consumo de cursos sin IA
   * @return el consumo de las llamadas sin key registrada, por proveedor; no
   *     descuenta de ningún saldo */
  Map<String, BigDecimal> consumedWithoutCredential(boolean includeNonAi);

  // Gasto del período (2026-10-23): lo que gastó cada key entre dos fechas, con
  // la misma valorización de los tokens que el saldo.
  /** @param filter período y si cuenta los cursos sin IA
   * @param credentialIds keys a leer; vacío deja solo lo gastado sin key
   * @return lo gastado por cada key pedida y, aparte, lo gastado sin key */
  PeriodSpend spentInPeriod(ConsumptionFilter filter, Collection<UUID> credentialIds);

  /** @param courseCohortId curso-cohorte
   * @param includeNonAi si cuenta el consumo cuando el curso no usa IA
   * @return el costo exacto acumulado de cada usuario del curso */
  Map<UUID, BigDecimal> consumedByUser(UUID courseCohortId, boolean includeNonAi);

  /** @param courseCohortId curso-cohorte
   * @param includeNonAi si cuenta el consumo cuando el curso no usa IA
   * @return el costo exacto acumulado de todo el curso */
  BigDecimal consumedInCourse(UUID courseCohortId, boolean includeNonAi);

  /** @param query filtros de consumo
   * @return cohortes con consumo o asignaciones en la organización */
  List<UUID> userCandidateCourses(UserQuery query);

  /** @param query filtros y página
   * @param eligible miembros del rol solicitado, por cohorte
   * @return página agregada y total antes del límite */
  default UserConsumptionPage userPage(UserQuery query, Map<UUID, ? extends Collection<UUID>> eligible) {
    return userPage(query, eligible, Map.of());
  }

  /** @param query filtros y página
   * @param eligible miembros del rol solicitado, por cohorte
   * @param ranks posiciones alfabéticas de usuarios o cohortes
   * @return página agregada y total antes del límite */
  UserConsumptionPage userPage(
      UserQuery query, Map<UUID, ? extends Collection<UUID>> eligible, Map<UUID, Integer> ranks);

  /** @param byCredential gasto de cada key con llamadas, por id de key
   * @param withoutCredential gasto de las llamadas sin key, por proveedor */
  record PeriodSpend(Map<UUID, BigDecimal> byCredential, Map<String, BigDecimal> withoutCredential) {
    /** Un período sin gasto. */
    public static final PeriodSpend NONE = new PeriodSpend(Map.of(), Map.of());
  }
}
