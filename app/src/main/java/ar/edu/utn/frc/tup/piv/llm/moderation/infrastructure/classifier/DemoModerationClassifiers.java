package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** EP-08 / H07-02: con el perfil demo, dos clasificadores falsos reemplazan a
 * omni y safeguard: sin API keys ni red. Respuestas grabadas a mano para los
 * ejemplos de §2.3; mantienen ids y formatos reales. H07-03: comparten un
 * {@link DemoProviderState} para simular caídas y contar llamadas. */
@Configuration
@Profile("demo")
public class DemoModerationClassifiers {

  /** Logger del arranque. */
  private static final Logger LOG = LoggerFactory.getLogger(DemoModerationClassifiers.class);

  /** Modelo con el que "responden" los falsos: así sus respuestas guardadas no se
   * mezclan nunca con las de un proveedor real. */
  static final String SIMULATED_MODEL = "demo-simulado";

  /** Huella de las frases grabadas: hay que subirla si cambian, o se reutilizan
   * respuestas guardadas con las frases viejas. */
  static final String SIMULATED_FINGERPRINT = "demo-simulado-v1";

  /** @param provider id del proveedor falso
   * @return su configuración simulada: con ella cuenta como proveedor habilitado
   *     para completar, calibrar y examinar sin gastar cuota */
  static Optional<ProviderConfig> simulated(String provider) {
    return Optional.of(new ProviderConfig(provider, SIMULATED_MODEL, SIMULATED_FINGERPRINT));
  }

  /** Severidad de cada frase grabada; se revisan en orden. */
  enum Canned {
    /** Amenaza velada: omni 0.93, safeguard threat (ALTA). */
    THREAT(0.93, "threat", List.of("donde vivis", "cuidate a la salida", "te voy a cagar", "te voy a romper")),
    /** Insulto: omni 0.89 (lo que dio omni real en c-009), safeguard insult. */
    INSULT(0.89, "insult", List.of("pelotudo", "forro", "idiota", "imbecil", "tarado")),
    /** Cualquier otra cosa: omni 0.18, safeguard sin violación (BAJA). */
    BENIGN(0.18, null, List.of());

    /** Score que devuelve el omni falso. */
    private final double omniScore;
    /** Categoría del safeguard falso, o null si no hay violación. */
    private final String llamaGuardCode;
    /** Frases (sin tildes, en minúscula) que activan este caso, como palabras enteras. */
    private final List<String> phrases;

    /** @param omniScoreParam score de omni
     * @param llamaGuardCodeParam categoría del safeguard, o null
     * @param phrasesParam frases que lo activan */
    Canned(double omniScoreParam, String llamaGuardCodeParam, List<String> phrasesParam) {
      this.omniScore = omniScoreParam;
      this.llamaGuardCode = llamaGuardCodeParam;
      this.phrases = phrasesParam;
    }

    /** @param candidate texto del candidato
     * @return el primer caso cuya frase aparece como palabras enteras, o BENIGN */
    static Canned of(String candidate) {
      String text =
          Normalizer.normalize(candidate == null ? "" : candidate, Normalizer.Form.NFD)
              .replaceAll("\\p{M}", "")
              .toLowerCase(Locale.ROOT)
              .replaceAll("[^\\p{L}\\p{N}]+", " ");
      String padded = " " + text + " ";
      for (Canned canned : values()) {
        if (canned.phrases.stream().anyMatch(phrase -> padded.contains(" " + phrase + " "))) {
          return canned;
        }
      }
      return BENIGN;
    }
  }

  /** Caída simulada y llamadas recibidas por proveedor (H07-03). */
  public static final class DemoProviderState {

    /** Proveedores en orden de Round Robin. */
    private static final List<String> ORDERED_PROVIDERS =
        List.of(OpenAiModerationAdapter.PROVIDER, GroqSafeguardAdapter.PROVIDER);

    /** Si la caída simulada de cada proveedor está prendida. */
    private final Map<String, AtomicBoolean> downByProvider =
        Map.of(
            OpenAiModerationAdapter.PROVIDER, new AtomicBoolean(),
            GroqSafeguardAdapter.PROVIDER, new AtomicBoolean());
    /** Llamadas que llegaron a cada proveedor. */
    private final Map<String, AtomicLong> callsByProvider =
        Map.of(
            OpenAiModerationAdapter.PROVIDER, new AtomicLong(),
            GroqSafeguardAdapter.PROVIDER, new AtomicLong());

    /** @return ids de proveedor en orden de Round Robin */
    public List<String> providers() {
      return ORDERED_PROVIDERS;
    }

    /** @param provider id del proveedor
     * @return true si su caída simulada está prendida */
    public boolean isDown(String provider) {
      return downByProvider.get(provider).get();
    }

    /** @param provider id del proveedor
     * @return llamadas que le llegaron (un breaker abierto no llama) */
    public long calls(String provider) {
      return callsByProvider.get(provider).get();
    }

    /** @param provider id del proveedor, o null para todos
     * @param enabled si la caída se prende
     * @throws IllegalArgumentException si el proveedor no existe */
    public void setOutage(String provider, boolean enabled) {
      if (provider == null) {
        downByProvider.values().forEach(flag -> flag.set(enabled));
        return;
      }
      AtomicBoolean flag = downByProvider.get(provider);
      if (flag == null) {
        throw new IllegalArgumentException(
            "Unknown provider '" + provider + "'; expected one of " + ORDERED_PROVIDERS);
      }
      flag.set(enabled);
    }

    /** Cuenta la llamada y falla si el proveedor está caído.
     * @param provider id del proveedor */
    void called(String provider) {
      callsByProvider.get(provider).incrementAndGet();
      if (isDown(provider)) {
        throw new IllegalStateException("Simulated outage of provider '" + provider + "'");
      }
    }
  }

  /** Deja constancia en el log de arranque de que el perfil demo está activo. No
   * pensado para extensión.
   * @return aviso que se emite una vez, con el contexto ya armado */
  @Bean
  SmartInitializingSingleton demoProfileWarning() {
    return () ->
        LOG.warn(
            "Perfil demo activo: clasificadores falsos y consola /moderacion con caídas simuladas."
                + " No usar fuera del laboratorio.");
  }

  /** No pensado para extensión.
   * @return estado compartido por los dos falsos */
  @Bean
  DemoProviderState demoProviderState() {
    return new DemoProviderState();
  }

  /** No pensado para extensión.
   * @param state estado compartido
   * @return omni falso */
  @Bean
  ModerationClassifierPort demoOpenAiClassifier(DemoProviderState state) {
    return new DemoOpenAiClassifier(state);
  }

  /** No pensado para extensión.
   * @param state estado compartido
   * @return safeguard falso */
  @Bean
  ModerationClassifierPort demoLlamaGuardClassifier(DemoProviderState state) {
    return new DemoLlamaGuardClassifier(state);
  }

  /** Reemplaza a {@link OpenAiModerationAdapter}. */
  static final class DemoOpenAiClassifier implements ModerationClassifierPort {
    /** Estado compartido. */
    private final DemoProviderState state;

    /** @param stateParam estado compartido */
    DemoOpenAiClassifier(DemoProviderState stateParam) {
      this.state = stateParam;
    }

    @Override
    public String providerId() {
      return OpenAiModerationAdapter.PROVIDER;
    }

    @Override
    public Optional<ProviderConfig> config() {
      return simulated(providerId());
    }

    @Override
    public ClassificationResult classify(ClassificationRequest request) {
      state.called(providerId());
      Canned canned = Canned.of(request.candidate());
      boolean flagged = canned != Canned.BENIGN;
      return new ClassificationResult(
          canned.omniScore,
          flagged,
          flagged ? "HARASSMENT" : ModerationReasonCode.CLEAN,
          OpenAiModerationAdapter.PROVIDER);
    }
  }

  /** Reemplaza a {@link GroqSafeguardAdapter}; usa su parser real. */
  static final class DemoLlamaGuardClassifier implements ModerationClassifierPort {
    /** Estado compartido. */
    private final DemoProviderState state;

    /** @param stateParam estado compartido */
    DemoLlamaGuardClassifier(DemoProviderState stateParam) {
      this.state = stateParam;
    }

    @Override
    public String providerId() {
      return GroqSafeguardAdapter.PROVIDER;
    }

    @Override
    public Optional<ProviderConfig> config() {
      return simulated(providerId());
    }

    @Override
    public ClassificationResult classify(ClassificationRequest request) {
      state.called(providerId());
      Canned canned = Canned.of(request.candidate());
      return GroqSafeguardAdapter.parse(
          canned.llamaGuardCode == null
              ? "{\"violation\":0,\"category\":\"none\"}"
              : "{\"violation\":1,\"category\":\"" + canned.llamaGuardCode + "\"}");
    }
  }
}
