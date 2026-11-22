package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** @param reasoningEffort none, low, medium o high; nulo: no se manda
 * @param maxOutputTokens tope de tokens de salida por llamada (512-16384)
 * @param callTimeout timeout de cada llamada, positivo
 * @param temperatureZero true si se pide temperatura 0
 * @param seedBase semilla de la primera llamada (la n-ésima suma n)
 * @param rule regla de puntuación escalonada o fija */
// Todo lo que cambia el resultado además del modelo y la rúbrica. La
// calibración lo guarda con la corrida (inference_policy.profile) y el
// evaluador lo aplica: lo que se certifica es lo que se usa.
public record EvaluationProfile(String reasoningEffort, int maxOutputTokens, Duration callTimeout,
    boolean temperatureZero, long seedBase, StagedScoringRule rule) {

  /** Versión del formato guardado. */
  public static final String VERSION = "v3";
  /** Tope de salida de las corridas anteriores al perfil. */
  public static final int LEGACY_MAX_OUTPUT_TOKENS = 4096;
  /** Llamadas fijas de las corridas anteriores al perfil. */
  public static final int LEGACY_CALLS = 5;
  /** Dispersión que vuelve dudosa la nota en las corridas anteriores al perfil: es
   * lo que certificaron, así que no sigue el umbral actual. */
  public static final int LEGACY_DOUBT_SPREAD = 15;

  /** Valores admitidos para el esfuerzo de razonamiento. */
  private static final Set<String> EFFORTS = Set.of("none", "low", "medium", "high");
  /** Tope de salida mínimo. */
  private static final int MIN_OUTPUT_TOKENS = 512;
  /** Tope de salida máximo. */
  private static final int MAX_OUTPUT_TOKENS = 16_384;

  /** Valida los rangos y normaliza el esfuerzo. */
  public EvaluationProfile {
    if (reasoningEffort != null) {
      reasoningEffort = reasoningEffort.trim().toLowerCase(Locale.ROOT);
      if (!EFFORTS.contains(reasoningEffort)) {
        throw new IllegalArgumentException("reasoningEffort debe ser none, low, medium o high");
      }
    }
    if (maxOutputTokens < MIN_OUTPUT_TOKENS || maxOutputTokens > MAX_OUTPUT_TOKENS) {
      throw new IllegalArgumentException("maxOutputTokens debe estar entre 512 y 16384");
    }
    if (callTimeout == null || callTimeout.isNegative() || callTimeout.isZero()) {
      throw new IllegalArgumentException("callTimeout debe ser positivo");
    }
    if (rule == null) {
      throw new IllegalArgumentException("rule es obligatoria");
    }
  }

  /** Perfil de las calibraciones anteriores al perfil de evaluación (sin
   * {@code inference_policy.profile}): cinco llamadas fijas con la mediana, el
   * razonamiento por defecto del proveedor y 4096 tokens de salida. Es lo que
   * esas corridas certificaron.
   * @param callTimeout timeout de cada llamada, el del evaluador
   * @return el perfil legacy */
  public static EvaluationProfile legacy(Duration callTimeout) {
    return new EvaluationProfile(null, LEGACY_MAX_OUTPUT_TOKENS, callTimeout, true, 0L,
        StagedScoringRule.fixed(LEGACY_CALLS, LEGACY_DOUBT_SPREAD));
  }

  /** @return vista plana para el JSONB, con claves estables y versión */
  public Map<String, Object> toAuditMap() {
    var values = new LinkedHashMap<String, Object>();
    values.put("version", VERSION);
    values.put("reasoningEffort", reasoningEffort);
    values.put("maxOutputTokens", maxOutputTokens);
    values.put("callTimeoutMs", callTimeout.toMillis());
    values.put("temperatureZero", temperatureZero);
    values.put("seedBase", seedBase);
    var ruleValues = new LinkedHashMap<String, Object>();
    ruleValues.put("initialCalls", rule.initialCalls());
    ruleValues.put("maxCalls", rule.maxCalls());
    ruleValues.put("agreementFinal", rule.agreementFinal());
    ruleValues.put("agreementDimension", rule.agreementDimension());
    ruleValues.put("doubtSpread", rule.doubtSpread());
    values.put("rule", java.util.Collections.unmodifiableMap(ruleValues));
    return java.util.Collections.unmodifiableMap(values);
  }

  /** Lee un perfil guardado por {@link #toAuditMap()}, también tras JSON.
   * @param values mapa con la forma de {@link #toAuditMap()}
   * @return el perfil
   * @throws IllegalArgumentException si falta un dato, hay otra versión o
   *     está fuera de rango */
  public static EvaluationProfile fromAuditMap(Map<String, ?> values) {
    if (!VERSION.equals(values.get("version"))) {
      throw new IllegalArgumentException("Versión de perfil no soportada: " + values.get("version"));
    }
    Object rawRule = values.get("rule");
    if (!(rawRule instanceof Map<?, ?> ruleValues)) {
      throw new IllegalArgumentException("El perfil no trae rule");
    }
    Object effort = values.get("reasoningEffort");
    return new EvaluationProfile(
        effort == null ? null : effort.toString(),
        (int) number(values, "maxOutputTokens"),
        Duration.ofMillis(number(values, "callTimeoutMs")),
        Boolean.TRUE.equals(values.get("temperatureZero")),
        number(values, "seedBase"),
        new StagedScoringRule((int) number(ruleValues, "initialCalls"), (int) number(ruleValues, "maxCalls"),
            (int) number(ruleValues, "agreementFinal"), (int) number(ruleValues, "agreementDimension"),
            (int) number(ruleValues, "doubtSpread")));
  }

  private static long number(Map<?, ?> values, String key) {
    if (values.get(key) instanceof Number value) {
      return value.longValue();
    }
    throw new IllegalArgumentException("El perfil no trae " + key + " numérico");
  }
}
