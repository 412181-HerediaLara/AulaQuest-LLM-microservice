package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorTranscriptBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Policy is capability-driven; it never branches on a provider name. */
@Component
public class CalibrationInferencePolicy {
  /** Tope de salida aplicado por esta política. */
  private final int maxOutputTokens;
  /** Esfuerzo de razonamiento de la calibración; {@code null}: no se manda. */
  private final String reasoningEffort;
  /** Propiedades de la calibración: regla de puntuación y tope de salida. */
  private final CalibrationRepetitionProperties repetitionProperties;
  /** Timeout de cada llamada, que forma parte del perfil. */
  private final java.time.Duration callTimeout;
  /** Regla escalonada; nula: modo fijo con las repeticiones configuradas. */
  private final StagedScoringProperties staged;
  /** Tope de la conversación que ve el modelo, igual al del evaluador. */
  private final int transcriptLimit;
  /** Razonamiento y tope de B y del árbitro ({@code llm.evaluation-team.*}),
   * los mismos con que los llama el evaluador de intentos; nulo: los del perfil. */
  private EvaluationTeamSettings team;

  /** Crea la política con el tope de salida propio de la calibración
   * ({@code llm.calibration.max-output-tokens}), separado del del evaluador de
   * intentos: los modelos de razonamiento gastan parte del tope pensando y con
   * 2048 se cortaron por longitud 13 de 800 llamadas.
   * @param propertiesParam propiedades de calibración con el tope de salida */
  public CalibrationInferencePolicy(CalibrationRepetitionProperties propertiesParam) {
    this(propertiesParam, CalibrationTimingProperties.defaults(), null);
  }

  /** Con el timeout de llamada y la regla del perfil de evaluación.
   * @param propertiesParam propiedades con el tope de salida
   * @param timing tiempos de la corrida
   * @param stagedParam regla escalonada, o nulo para el modo fijo */
  public CalibrationInferencePolicy(CalibrationRepetitionProperties propertiesParam,
      CalibrationTimingProperties timing, StagedScoringProperties stagedParam) {
    this(propertiesParam, timing, stagedParam, EvaluatorTranscriptBudget.DEFAULT_MAX_CHARS);
  }

  /** Con el tope de la conversación del evaluador de intentos.
   * @param propertiesParam propiedades con el tope de salida
   * @param timing tiempos de la corrida
   * @param stagedParam regla escalonada, o nulo para el modo fijo
   * @param transcriptMaxCharsParam {@code llm.evaluation.transcript.max-chars} */
  @Autowired
  public CalibrationInferencePolicy(CalibrationRepetitionProperties propertiesParam,
      CalibrationTimingProperties timing, StagedScoringProperties stagedParam,
      @org.springframework.beans.factory.annotation.Value("${llm.evaluation.transcript.max-chars:60000}")
      int transcriptMaxCharsParam) {
    this.transcriptLimit = transcriptMaxCharsParam;
    this.staged = stagedParam;
    this.repetitionProperties = propertiesParam;
    this.maxOutputTokens = propertiesParam.maxOutputTokens();
    this.reasoningEffort = propertiesParam.reasoningEffort();
    this.callTimeout = timing.callTimeout();
  }

  /** @param teamParam razonamiento y tope de B y del árbitro, compartidos con el evaluador de intentos */
  @Autowired(required = false)
  public void setTeamSettings(EvaluationTeamSettings teamParam) {
    this.team = teamParam;
  }

  /** Miembro del equipo que se llama con su propia configuración. */
  public enum TeamMember {
    /** Evaluador B. */
    EVALUATOR_B,
    /** Árbitro. */
    ARBITER
  }

  /** Settings de B o del árbitro: lo certificado es lo que se aplica, así que
   * el razonamiento y el tope son los de {@code llm.evaluation-team.*}, los
   * mismos con que los llama el evaluador de intentos; el resto (temperatura,
   * semilla, JSON) sale de las capacidades como en {@link #resolve}.
   * @param capabilities capacidades declaradas del modelo del miembro
   * @param seed semilla determinística
   * @param member B o el árbitro
   * @return settings efectivos del miembro */
  public EffectiveSettings resolveMember(CalibrationModelCapabilities capabilities, long seed, TeamMember member) {
    EffectiveSettings base = resolve(capabilities, seed);
    if (team == null) {
      return base;
    }
    boolean b = member == TeamMember.EVALUATOR_B;
    var s = base.settings();
    var settings = new InferenceSettings(s.policyVersion(), s.temperature(), s.topP(), s.topK(), s.seed(),
        s.structuredJson(), b ? team.evaluatorBMaxOutputTokens() : team.arbiterMaxOutputTokens(),
        b ? team.evaluatorBReasoningEffort() : team.arbiterReasoningEffort());
    return new EffectiveSettings(settings, capabilities, base.profile());
  }

  /** Arma settings de inferencia activando cada parámetro solo si el
   * proveedor lo soporta según sus {@code capabilities}. La salida JSON
   * estructurada se pide solo si el modelo la admite; si no, queda en false.
   * @param capabilities capacidades declaradas del proveedor/modelo
   * @param seed semilla determinística, usada solo si el proveedor la soporta
   * @return settings efectivos junto con las capacidades que los originaron */
  public EffectiveSettings resolve(CalibrationModelCapabilities capabilities, long seed) {
    var settings =
        new InferenceSettings(
            "v2",
            capabilities.inference().temperature() ? 0d : null,
            capabilities.inference().topP() ? 1d : null,
            null,
            capabilities.inference().seed() ? seed : null,
            capabilities.features() != null && capabilities.features().structuredJson(),
            maxOutputTokens,
            reasoningEffort);
    var profile = new EvaluationProfile(reasoningEffort, maxOutputTokens, callTimeout,
        capabilities.inference().temperature(), seed, scoringRule());
    return new EffectiveSettings(settings, capabilities, profile);
  }

  /** @return la regla escalonada configurada, o el modo fijo con las
   *     repeticiones de la calibración si no hay */
  public StagedScoringRule scoringRule() {
    return staged == null
        ? StagedScoringRule.fixed(repetitionProperties.repetitions(),
            repetitionProperties.unstableSpread())
        : staged.toRule(repetitionProperties.unstableSpread());
  }

  /** @return el perfil por defecto de la configuración, el de una rúbrica
   *     institucional que no tiene calibración: lo mismo que se calibra, sin
   *     esperar a que el proveedor declare capacidades (el evaluador descarta
   *     lo que el modelo no admite) */
  public EvaluationProfile defaultProfile() {
    return new EvaluationProfile(reasoningEffort, maxOutputTokens, callTimeout, true, 0L, scoringRule());
  }

  /** @return tope de caracteres de la conversación que ve el modelo, el mismo
   *     que usa el evaluador de intentos */
  public int transcriptMaxChars() {
    return transcriptLimit;
  }

  /** @return true si la regla escalonada está configurada */
  public boolean isStaged() {
    return staged != null;
  }

  /** Resultado de {@link #resolve}: settings efectivamente aplicados junto
   * con las capacidades del proveedor que los determinaron.
   * @param settings settings de inferencia resueltos
   * @param capabilities capacidades del proveedor usadas para resolverlos
   * @param profile perfil de evaluación de la corrida (regla, tiempos,
   *     razonamiento), que se guarda junto con ellos */
  public record EffectiveSettings(
      InferenceSettings settings, CalibrationModelCapabilities capabilities, EvaluationProfile profile) {
    /** Vista plana e inmutable de los settings y capacidades, con claves
     * estables para logging/auditoría, independientes de los nombres de
     * campo del record.
     * @return vista inmutable de los settings y las capacidades */
    public Map<String, Object> auditView() {
      var values = new LinkedHashMap<String, Object>();
      values.put("version", settings.policyVersion());
      values.put("temperature", settings.temperature());
      values.put("topP", settings.topP());
      values.put("topK", settings.topK());
      values.put("seed", settings.seed());
      values.put("structuredJson", settings.structuredJson());
      values.put("maxOutputTokens", settings.maxOutputTokens());
      values.put("capabilities", capabilities);
      values.put("profile", profile.toAuditMap());
      return java.util.Collections.unmodifiableMap(values);
    }
  }
}
