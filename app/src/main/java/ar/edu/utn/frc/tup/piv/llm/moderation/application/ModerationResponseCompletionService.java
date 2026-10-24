package ar.edu.utn.frc.tup.piv.llm.moderation.application;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CompletionScope;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ResponsesStatus;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusCase;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusDataset;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.StoredProviderResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCompletionLockPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCorpusPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProviderResponsePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Completa en segundo plano las respuestas que faltan de un proveedor sobre
 * los textos del corpus (MOD-H10b). Pide solo lo que falta, respeta el ritmo
 * del proveedor y se detiene ante un 429 o un proveedor caído: lo guardado hasta
 * ahí queda. Un candado de Postgres evita dos corridas a la vez. Nunca acepta
 * texto libre: solo los sets del corpus. */
@Service
public class ModerationResponseCompletionService {

  /** Logger de la clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(ModerationResponseCompletionService.class);
  /** Milisegundos en un minuto. */
  private static final double MS_PER_MINUTE = 60_000.0;
  /** Tope de causas que se recorren al buscar un 429. */
  private static final int MAX_CAUSE_DEPTH = 10;
  /** Una corrida se detuvo por el límite de pedidos del proveedor. */
  static final String RATE_LIMITED = "RATE_LIMITED";
  /** Una corrida se detuvo porque el proveedor falló. */
  static final String PROVIDER_DOWN = "PROVIDER_DOWN";

  /** Proveedores habilitados. */
  private final ModerationProvidersPort providers;
  /** Respuestas guardadas. */
  private final ModerationProviderResponsePort responses;
  /** Casos del corpus. */
  private final ModerationCorpusPort corpus;
  /** Candado entre instancias. */
  private final ModerationCompletionLockPort lock;
  /** Ritmo por proveedor. */
  private final CompletionRates rates;
  /** Por qué se detuvo la última corrida de cada proveedor en esta instancia. */
  private final Map<String, String> stopped = new ConcurrentHashMap<>();
  /** Corre las completaciones en segundo plano, una a la vez. */
  private final ExecutorService runner = Executors.newSingleThreadExecutor(task -> {
    Thread thread = new Thread(task, "moderation-completion");
    thread.setDaemon(true);
    return thread;
  });

  /** @param providersParam proveedores habilitados
   * @param responsesParam respuestas guardadas
   * @param corpusParam casos del corpus
   * @param lockParam candado entre instancias
   * @param ratesParam ritmo por proveedor */
  public ModerationResponseCompletionService(
      ModerationProvidersPort providersParam,
      ModerationProviderResponsePort responsesParam,
      ModerationCorpusPort corpusParam,
      ModerationCompletionLockPort lockParam,
      CompletionRates ratesParam) {
    this.providers = providersParam;
    this.responses = responsesParam;
    this.corpus = corpusParam;
    this.lock = lockParam;
    this.rates = ratesParam;
  }

  /** @return qué guardó y qué falta de cada proveedor habilitado */
  public ResponsesStatus status() {
    return new ResponsesStatus(
        providers.cacheable().stream().map(this::statusOf).toList());
  }

  /** Confirma y completa en segundo plano lo que falta, sin esperar.
   * @param provider id del proveedor
   * @param scope sets a completar
   * @param confirmedCalls las llamadas que el ADMIN vio que faltaban
   * @return el estado, con la corrida en curso
   * @throws PolicyRuleViolation si no hay proveedor, falta o cambió algo */
  public ResponsesStatus complete(String provider, CompletionScope scope, int confirmedCalls) {
    ModerationClassifierPort classifier = providers.cacheable().stream()
        .filter(c -> c.providerId().equals(provider)).findFirst()
        .orElseThrow(() -> violation(PolicyRuleViolation.Kind.INVALID, "provider_not_enabled",
            "El proveedor no está habilitado", Map.of()));
    ProviderConfig config = classifier.config().orElseThrow();
    Map<String, ClassificationRequest> missing = missing(config, scope);
    if (missing.isEmpty()) {
      throw violation(PolicyRuleViolation.Kind.INVALID, "nothing_to_complete",
          "No falta ninguna respuesta", Map.of());
    }
    if (missing.size() != confirmedCalls) {
      throw violation(PolicyRuleViolation.Kind.CONFLICT, "missing_calls_changed",
          "Lo que falta cambió desde que lo viste: volvé a confirmar",
          Map.of("missing_calls", missing.size()));
    }
    ModerationCompletionLockPort.Held held = acquire(provider);
    Runnable job = job(classifier, config, missing, held);
    stopped.remove(provider);
    try {
      runner.execute(job);
    } catch (java.util.concurrent.RejectedExecutionException rejected) {
      held.close();
      throw rejected;
    }
    return status();
  }

  private ModerationCompletionLockPort.Held acquire(String provider) {
    return lock.tryAcquire(provider).orElseThrow(() ->
        violation(PolicyRuleViolation.Kind.CONFLICT, "completion_in_progress",
            "Ya hay una corrida para ese proveedor", Map.of()));
  }

  private Runnable job(
      ModerationClassifierPort classifier,
      ProviderConfig config,
      Map<String, ClassificationRequest> missing,
      ModerationCompletionLockPort.Held held) {
    var captured = ModerationExecutionContext.capture(() -> {
      run(classifier, config, missing, held);
      return null;
    });
    return new CompletionJob(captured::get, held);
  }

  /** Detiene el segundo plano al apagar la aplicación. */
  @PreDestroy
  public void shutdown() {
    runner.shutdownNow().stream().filter(CompletionJob.class::isInstance)
        .map(CompletionJob.class::cast).forEach(job -> job.held().close());
  }

  /** Queued work owns its lock even when it never starts.
   * @param body completion body
   * @param held held lock */
  private record CompletionJob(Runnable body, ModerationCompletionLockPort.Held held) implements Runnable {
    @Override
    public void run() {
      body.run();
    }
  }

  private ResponsesStatus.ProviderStatus statusOf(ModerationClassifierPort classifier) {
    ProviderConfig config = classifier.config().orElseThrow();
    Map<String, ClassificationRequest> calibration = requests(corpus.all(CorpusDataset.CALIBRATION));
    Map<String, ClassificationRequest> golden = requests(corpus.all(CorpusDataset.GOLDEN));
    Set<String> needed = new HashSet<>(calibration.keySet());
    needed.addAll(golden.keySet());
    Map<String, StoredProviderResponse> stored = responses.findAll(needed, config);
    int total = (int) needed.stream().filter(h -> !stored.containsKey(h)).count();
    Instant oldest = stored.values().stream().map(StoredProviderResponse::createdAt)
        .min(Instant::compareTo).orElse(null);
    Double rate = rates.callsPerMinute().get(config.provider());
    return new ResponsesStatus.ProviderStatus(config.provider(), config.model(), stored.size(),
        new ResponsesStatus.Missing(total, absent(calibration, stored), absent(golden, stored),
            oldest),
        new ResponsesStatus.Pace(rate, rate == null || total == 0 ? null : total / rate),
        new ResponsesStatus.Run(lock.isHeld(config.provider()), stopped.get(config.provider())));
  }

  private Map<String, ClassificationRequest> missing(ProviderConfig config, CompletionScope scope) {
    List<CorpusCase> cases = new ArrayList<>();
    if (scope != CompletionScope.GOLDEN) {
      cases.addAll(corpus.all(CorpusDataset.CALIBRATION));
    }
    if (scope != CompletionScope.CALIBRATION) {
      cases.addAll(corpus.all(CorpusDataset.GOLDEN));
    }
    Map<String, ClassificationRequest> needed = requests(cases);
    Set<String> stored = responses.findAll(needed.keySet(), config).keySet();
    return needed.entrySet().stream().filter(e -> !stored.contains(e.getKey()))
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a,
            LinkedHashMap::new));
  }

  private static Map<String, ClassificationRequest> requests(List<CorpusCase> cases) {
    Map<String, ClassificationRequest> byHash = new LinkedHashMap<>();
    cases.forEach(one -> byHash.putIfAbsent(CorpusRequests.hashOf(one), CorpusRequests.of(one)));
    return byHash;
  }

  private static int absent(
      Map<String, ClassificationRequest> needed, Map<String, StoredProviderResponse> stored) {
    return (int) needed.keySet().stream().filter(h -> !stored.containsKey(h)).count();
  }

  private void run(
      ModerationClassifierPort classifier,
      ProviderConfig config,
      Map<String, ClassificationRequest> missing,
      ModerationCompletionLockPort.Held held) {
    try (held) {
      Double rate = rates.callsPerMinute().get(config.provider());
      long pauseMs = rate == null ? 0 : Math.round(MS_PER_MINUTE / rate);
      boolean first = true;
      for (Map.Entry<String, ClassificationRequest> one : missing.entrySet()) {
        if (!first && pauseMs > 0) {
          Thread.sleep(pauseMs);
        }
        first = false;
        responses.save(one.getKey(), config, classifier.classify(one.getValue()));
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (RuntimeException e) {
      stopped.put(config.provider(), reasonOf(e));
      LOG.warn("La corrida de {} se detuvo: {}", config.provider(), e.getClass().getSimpleName());
    }
  }

  /** El mensaje de un HTTP 429 empieza con el código; no se importa el cliente
   * HTTP a esta capa. Con el AI Gateway el 429 llega envuelto, así que se mira
   * la cadena de causas. El mensaje puede traer texto del proveedor: solo se
   * mira el prefijo y nunca se registra.
   * @param failure por qué falló la llamada
   * @return RATE_LIMITED si fue un 429, si no PROVIDER_DOWN */
  static String reasonOf(RuntimeException failure) {
    Throwable current = failure;
    for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
      String message = current.getMessage();
      if (message != null && message.startsWith("429")) {
        return RATE_LIMITED;
      }
      current = current.getCause();
    }
    return PROVIDER_DOWN;
  }

  private static PolicyRuleViolation violation(
      PolicyRuleViolation.Kind kind, String code, String message, Map<String, Object> extras) {
    return new PolicyRuleViolation(kind, code, message, extras);
  }
}
