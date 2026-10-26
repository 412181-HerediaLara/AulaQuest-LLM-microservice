package ar.edu.utn.frc.tup.piv.llm.application.service.agent;

import java.util.List;
import java.util.Objects;

/** Lugar de la mención; el fondo va al prompt como dato no confiable.
 * @param source por dónde llegó la mención
 * @param type uno de {@link #TYPES}; {@code null} por HTTP sin contexto
 * @param id canal o hilo del foro
 * @param triggerMessageId mensaje, post, respuesta o comentario que mencionó
 * @param background título del hilo, texto respondido y últimos mensajes */
public record MentionContext(
    MentionSource source, String type, String id, String triggerMessageId, Background background) {
  /** Mención por HTTP sin contexto, como hasta ahora. */
  public static final MentionContext NONE =
      new MentionContext(MentionSource.CHAT_HTTP, null, null, null, Background.EMPTY);

  /** Tipo del canal del curso. */
  public static final String COURSE_CHANNEL = "COURSE_CHANNEL";
  /** Tipos admitidos de lugar. */
  public static final List<String> TYPES =
      List.of(COURSE_CHANNEL, "FORUM_POST", "FORUM_ANSWER", "FORUM_COMMENT");

  /** Normaliza los nulos. */
  public MentionContext {
    source = Objects.requireNonNullElse(source, MentionSource.CHAT_HTTP);
    background = Objects.requireNonNullElse(background, Background.EMPTY);
  }

  /** @param threadTitle título del hilo del foro, o {@code null}
   * @param parentText post o respuesta al que contesta, o {@code null}
   * @param recentMessages últimos mensajes del canal antes de la mención */
  public record Background(String threadTitle, String parentText, List<PriorMessage> recentMessages) {
    /** Sin fondo. */
    public static final Background EMPTY = new Background(null, null, List.of());

    /** Copia defensiva de los mensajes. */
    public Background {
      recentMessages = List.copyOf(Objects.requireNonNullElse(recentMessages, List.of()));
    }

    /** @return si no trae nada para el prompt */
    public boolean isEmpty() {
      return isBlank(threadTitle) && isBlank(parentText) && recentMessages.isEmpty();
    }

    private static boolean isBlank(String text) {
      return text == null || text.isBlank();
    }
  }

  /** @param role student, teacher o agent
   * @param text texto del mensaje */
  public record PriorMessage(String role, String text) { }
}
