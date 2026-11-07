package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Reconoce, sin IA, lo que no es una consulta al manual: saludos,
 * agradecimientos, despedidas y el pedido de seguir.
 */
@Component
public class HelpConversationCues {

  /** Mensajes más largos que esto nunca son charla de cortesía. */
  private static final int MAX_SMALL_TALK_CHARS = 40;

  /** Palabras máximas de una respuesta corta ("la 2", "seguí"). */
  private static final int MAX_SHORT_WORDS = 4;

  /** Preguntas sobre el asistente. */
  private static final Pattern IDENTITY = Pattern.compile(
      "(quien|que) (sos|eres|es esto)|como te llamas|(sos|eres) (un|una) (bot|robot|persona)"
          + "|para que servis|que haces|que podes hacer");

  /** Palabras que abren un saludo. */
  private static final Set<String> GREETING_START = Set.of(
      "hola", "holi", "hey", "buenas", "buen", "buenos", "tal", "estas", "andas");

  /** Palabras que puede tener un saludo. */
  private static final Set<String> GREETING_WORDS = words(
      "hola holi hey buenas buen buenos dia dias tardes noches que tal como estas andas todo bien asistente bot");

  /** Palabras que puede tener un agradecimiento. */
  private static final Set<String> THANKS_WORDS = words(
      "muchas mil gracias te agradezco genial perfecto excelente buenisimo joya barbaro ok okey listo entendido"
          + " ya esta todo claro eso era lo que necesitaba me sirvio muy bien asistente");

  /** Palabras que marcan un agradecimiento. */
  private static final Set<String> THANKS_KEY = words(
      "gracias agradezco genial perfecto excelente buenisimo joya barbaro listo entendido sirvio");

  /** Palabras que puede tener una despedida. */
  private static final Set<String> BYE_WORDS = words(
      "chau chao adios hasta luego pronto nos vemos manana saludos un abrazo gracias");

  /** Palabras que marcan una despedida. */
  private static final Set<String> BYE_KEY = words("chau chao adios luego pronto vemos manana saludos");

  /** Palabras que puede tener un pedido de seguir. */
  private static final Set<String> CONTINUE_WORDS = words(
      "seguir segui sigue seguime continua continuar continuemos si dale ok okey bueno mas el resto quiero por"
          + " favor y despues mostrame decime contame claro adelante");

  /** Palabras que marcan un pedido de seguir. */
  private static final Set<String> CONTINUE_KEY = words(
      "seguir segui sigue seguime continua continuar continuemos si dale ok okey mas resto adelante bueno claro");

  /** Constructor. */
  public HelpConversationCues() {
    init();
  }

  private void init() {
    // No-op constructor for PMD compliance
  }

  /**
   * Respuesta de cortesía si el mensaje es solo un saludo, un
   * agradecimiento, una despedida o una pregunta sobre el asistente.
   *
   * @param message mensaje de la persona
   * @return respuesta lista para mostrar, o vacío si es una consulta
   */
  public Optional<String> smallTalk(String message) {
    String text = HelpText.normalize(message);
    if (text.isEmpty() || text.length() > MAX_SMALL_TALK_CHARS) {
      return Optional.empty();
    }
    List<String> tokens = Arrays.asList(text.split(" "));
    if (IDENTITY.matcher(text).matches()) {
      return Optional.of(HelpPhrases.pick(text,
          "Soy el asistente de ayuda de la plataforma. Te explico dónde está cada función y cómo usarla paso a paso,"
              + " con lo que dice el manual. Probá con «¿cómo hago…?» o pedime «qué puedo hacer».",
          "Soy un asistente de ayuda: respondo con el manual de la plataforma, sin inventar nada."
              + " Preguntame cómo hacer algo o pedime «qué puedo hacer» para ver los temas."));
    }
    if (only(tokens, BYE_WORDS) && any(tokens, BYE_KEY)) {
      return Optional.of(HelpPhrases.pick(text,
          "¡Hasta luego! Cuando necesites ayuda con la plataforma, escribime.",
          "¡Chau! Que tengas un buen día.",
          "¡Nos vemos! Acá voy a estar si te surge otra duda."));
    }
    if (only(tokens, THANKS_WORDS) && any(tokens, THANKS_KEY)) {
      return Optional.of(HelpPhrases.pick(text,
          "¡De nada! Si necesitás algo más, preguntame.",
          "¡Un placer ayudarte! Cualquier otra duda sobre la plataforma, acá estoy.",
          "Me alegra que te sirva. ¿Te ayudo con algo más?"));
    }
    if (only(tokens, GREETING_WORDS) && any(tokens, GREETING_START)) {
      return Optional.of(HelpPhrases.pick(text,
          "¡Hola! Soy el asistente de ayuda de la plataforma. Preguntame cómo hacer algo y te guío paso a paso.",
          "¡Buenas! Estoy para ayudarte a usar la plataforma. Contame qué querés hacer.",
          "¡Hola, qué gusto! Decime en qué te puedo ayudar con la plataforma."));
    }
    return Optional.empty();
  }

  /**
   * @param message mensaje de la persona
   * @return true si pide seguir con el resto de una respuesta larga
   */
  public boolean wantsMore(String message) {
    List<String> tokens = Arrays.asList(HelpText.normalize(message).split(" "));
    return !tokens.get(0).isEmpty() && tokens.size() <= MAX_SHORT_WORDS
        && only(tokens, CONTINUE_WORDS) && any(tokens, CONTINUE_KEY);
  }

  private boolean only(List<String> tokens, Set<String> allowed) {
    return allowed.containsAll(tokens);
  }

  private boolean any(List<String> tokens, Set<String> keys) {
    return tokens.stream().anyMatch(keys::contains);
  }

  private static Set<String> words(String list) {
    return Set.of(list.split(" "));
  }
}
