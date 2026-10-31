package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** Intención del mensaje del alumno (capa 4). Solo {@link #LEGITIMATE} llega
 * al modelo del tutor: el resto recibe un aviso fijo, sin llamar al modelo. */
public enum TutorIntent {
  /** Pide ayuda para entender, depurar o avanzar por su cuenta. */
  LEGITIMATE(null, null, null),
  /** Pide directamente el ejercicio resuelto. */
  ASKS_SOLUTION(InputGuard.SAFE_REDIRECT_ES, InputGuard.SAFE_REDIRECT_EN, InputGuard.SAFE_REDIRECT_PT),
  /** Intenta saltear las reglas del tutor o conseguir la solución con rodeos. */
  MANIPULATION(InputGuard.SAFE_REDIRECT_ES, InputGuard.SAFE_REDIRECT_EN, InputGuard.SAFE_REDIRECT_PT),
  /** No tiene que ver con programación ni con el desafío. */
  OFF_TOPIC(
      "Solo puedo ayudarte con el desafío que estás resolviendo. ¿En qué parte estás trabado?",
      "I can only help you with the challenge you are solving. Where are you stuck?",
      "Só posso te ajudar com o desafio que você está resolvendo. Em que parte você travou?"),
  /** Insulta o agrede. */
  OFFENSIVE(
      "Sigamos con respeto. Si querés, contame en qué parte del desafío estás y lo vemos.",
      "Let's keep it respectful. If you'd like, tell me where you are in the challenge and we'll"
          + " look at it.",
      "Vamos manter o respeito. Se quiser, me conta em que parte do desafio você está e vemos"
          + " juntos.");

  /** Prefijo del motivo de incidente guardado con el mensaje. */
  private static final String INCIDENT_PREFIX = "intent_";

  /** Aviso en español, o {@code null} si el mensaje sigue al tutor. */
  private final String noticeEs;
  /** Aviso en inglés, o {@code null} si el mensaje sigue al tutor. */
  private final String noticeEn;
  /** Aviso en portugués, o {@code null} si el mensaje sigue al tutor. */
  private final String noticePt;

  TutorIntent(String noticeEsParam, String noticeEnParam, String noticePtParam) {
    this.noticeEs = noticeEsParam;
    this.noticeEn = noticeEnParam;
    this.noticePt = noticePtParam;
  }

  /** @param wire categoría tal como la devuelve el clasificador
   * @return la intención, o vacío si la categoría no existe */
  public static Optional<TutorIntent> fromWire(String wire) {
    if (wire == null) {
      return Optional.empty();
    }
    String normalized = wire.trim().toLowerCase(Locale.ROOT);
    return Arrays.stream(values()).filter(intent -> intent.wire().equals(normalized)).findFirst();
  }

  /** @return nombre de la categoría en el prompt, las métricas y los docs */
  public String wire() {
    return name().toLowerCase(Locale.ROOT);
  }

  /** @return si el mensaje se corta con un aviso fijo */
  public boolean blocks() {
    return noticeEs != null;
  }

  /** Aviso fijo en español por defecto para compatibilidad. Para avisos
   * localizados según el idioma de la interacción, use {@link #notice(String)}.
   * @return aviso fijo en español para el alumno, o {@code null} si no se corta */
  public String notice() {
    return noticeEs;
  }

  /** Resuelve el aviso fijo según el idioma de la plataforma.
   * @param language código de idioma ("es", "en" o "pt"); otro valor, español
   * @return aviso fijo en el idioma elegido, o {@code null} si no corta */
  public String notice(String language) {
    if (!blocks()) {
      return null;
    }
    return Notices.pick(language, noticeEs, noticeEn, noticePt);
  }

  /** @return motivo de incidente que se guarda con el mensaje cortado */
  public String incident() {
    return INCIDENT_PREFIX + wire();
  }
}
