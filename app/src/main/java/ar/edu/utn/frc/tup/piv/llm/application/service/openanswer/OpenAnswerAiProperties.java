package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

// Camino con IA del corrector (llm.open-answer.ai.*), apagado por defecto.
// Los umbrales son provisorios hasta calibrarlos con respuestas reales (H02 T2).
// `//` y no Javadoc: Checkstyle exige @param por componente y PMD CommentSize
// topa el Javadoc en 6 líneas para records con muchos componentes.
// - enabled: si el camino con IA está encendido.
// - acceptSimilarity / rejectSimilarity: umbrales para aceptar o rechazar sin
//   el juez.
// - judgeMinConfidence: confianza mínima del juez para decidir solo.
// - timeout: espera máxima de cada intento al Gateway; no mayor que el plazo,
//   que es el que manda sobre el total.
// - deadline: plazo de todo el camino (similitud y juez), debajo del corte del
//   API Gateway.
// - judgeMinTime: lo mínimo (positivo) que tiene que quedar del plazo para
//   llamar al juez.
// - courseBudget: corte por bolsa agotada del curso (L7); sin dato, apagado.
@ConfigurationProperties(prefix = "llm.open-answer.ai")
public record OpenAnswerAiProperties(
    boolean enabled,
    double acceptSimilarity,
    double rejectSimilarity,
    double judgeMinConfidence,
    Duration timeout,
    Duration deadline,
    Duration judgeMinTime,
    CourseBudget courseBudget) {

  /** Corte del API Gateway de la plataforma: el plazo tiene que quedar abajo. */
  static final Duration API_GATEWAY_CUT = Duration.ofSeconds(25);

  /** Con el camino encendido, el plazo queda debajo del corte del API Gateway,
   * el tope por intento entra en el plazo y el mínimo del juez también: si no,
   * no arranca. */
  public OpenAnswerAiProperties {
    if (enabled) {
      if (!positiveWithin(deadline, API_GATEWAY_CUT, false)) {
        throw new IllegalArgumentException(
            "llm.open-answer.ai.deadline debe ser positivo y menor que " + API_GATEWAY_CUT.toSeconds()
                + " s");
      }
      if (!positiveWithin(timeout, deadline, true)) {
        throw new IllegalArgumentException(
            "llm.open-answer.ai.timeout debe ser positivo y no mayor que el plazo");
      }
      if (!positiveWithin(judgeMinTime, deadline, false)) {
        throw new IllegalArgumentException(
            "llm.open-answer.ai.judge-min-time debe ser positivo y menor que el plazo");
      }
    }
  }

  // Positivo y debajo del límite (o igual, si se admite).
  private static boolean positiveWithin(Duration value, Duration limit, boolean orEqual) {
    if (value == null || value.isNegative() || value.isZero()) {
      return false;
    }
    int compared = value.compareTo(limit);
    return compared < 0 || orEqual && compared == 0;
  }

  /** @return si el corrector corta con la bolsa del curso agotada */
  public boolean courseBudgetEnabled() {
    return courseBudget != null && courseBudget.enabled();
  }

  // Interruptor propio del corrector, independiente del corte del evaluador.
  /** @param enabled si el corrector corta con la bolsa del curso agotada */
  public record CourseBudget(boolean enabled) { }
}
