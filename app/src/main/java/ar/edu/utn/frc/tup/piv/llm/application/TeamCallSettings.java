package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy.TeamMember;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;

// Temperatura 0 (si el perfil la pide), topP 1, JSON estructurado y la semilla
// del perfil más el número de llamada; B y el árbitro llevan además el
// razonamiento y el tope de llm.evaluation-team.*. Lo que el modelo declara no
// aceptar lo descarta el adaptador, con el criterio de capacidades de la
// calibración.
/** Settings con que se llama a cada miembro del equipo al corregir un intento:
 * los mismos con que la calibración los certificó. */
public final class TeamCallSettings {
  /** {@code topP} que se pide; la calibración lo manda igual si el modelo lo admite. */
  public static final double TOP_P = 1d;
  /** Llamadas que se le dan a B por caso o intento: la segunda reintenta una falla. */
  public static final int B_ATTEMPTS = 2;
  /** Llamadas que se le dan al árbitro: la segunda reintenta una falla. */
  public static final int ARBITER_ATTEMPTS = 2;
  /** Número de la primera llamada del árbitro, para su semilla (después de las de B). */
  public static final int ARBITER_FIRST_CALL = B_ATTEMPTS;

  private TeamCallSettings() { }

  /** @param profile perfil certificado que rige
   * @param call número de la repetición, que se suma a la semilla
   * @param policy versión de política que queda en el registro de la llamada
   * @return settings de una llamada de A */
  public static InferenceSettings ofA(EvaluationProfile profile, int call, String policy) {
    return new InferenceSettings(policy, temperature(profile), TOP_P, null, profile.seedBase() + call, true,
        profile.maxOutputTokens(), profile.reasoningEffort());
  }

  /** @param profile perfil certificado que rige
   * @param team razonamiento y tope de B y del árbitro, o nulo para los del perfil
   * @param member B o el árbitro
   * @param call número de la llamada del miembro, que se suma a la semilla
   * @param policy versión de política que queda en el registro de la llamada
   * @return settings de una llamada de B o del árbitro */
  public static InferenceSettings ofMember(EvaluationProfile profile, EvaluationTeamSettings team,
      TeamMember member, int call, String policy) {
    boolean b = member == TeamMember.EVALUATOR_B;
    int maxOutputTokens = team == null ? profile.maxOutputTokens()
        : b ? team.evaluatorBMaxOutputTokens() : team.arbiterMaxOutputTokens();
    String effort = team == null ? profile.reasoningEffort()
        : b ? team.evaluatorBReasoningEffort() : team.arbiterReasoningEffort();
    return new InferenceSettings(policy, temperature(profile), TOP_P, null, profile.seedBase() + call, true,
        maxOutputTokens, effort);
  }

  private static Double temperature(EvaluationProfile profile) {
    return profile.temperatureZero() ? 0d : null;
  }
}
