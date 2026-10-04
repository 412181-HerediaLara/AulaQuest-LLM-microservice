package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class FakeModelAdapter implements ModelInvocationPort {
  private static final String PROVIDER = "fake";
  private static final String MODEL = "fake-socratic-v1";
  private static final String EVALUATOR_MODEL = "fake-evaluator-v1";
  private static final Pattern DIMENSION_LINE = Pattern.compile("(?m)^- (\\S+) \\(peso \\S+\\):");

  private final Duration artificialDelay;
  private final boolean forceInvalidResponse;

  public FakeModelAdapter() {
    this(Duration.ZERO, false);
  }

  FakeModelAdapter(Duration artificialDelay, boolean forceInvalidResponse) {
    this.artificialDelay = artificialDelay;
    this.forceInvalidResponse = forceInvalidResponse;
  }

  @Override
  public String provider() {
    return PROVIDER;
  }

  @Override
  public String model() {
    return MODEL;
  }

  @Override
  public ModelInvocationResult invoke(ResolvedModelInvocation invocation) {
    var request = invocation.request();
    if (!artificialDelay.isZero()) {
      try {
        Thread.sleep(artificialDelay.toMillis());
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("Adaptador fake interrumpido", exception);
      }
    }
    String model = request.function() == ModelFunction.EVALUATOR ? EVALUATOR_MODEL : MODEL;
    if (forceInvalidResponse) {
      return new ModelInvocationResult("", PROVIDER, model);
    }
    return new ModelInvocationResult(respond(request), PROVIDER, model);
  }

  private String respond(ModelInvocationRequest request) {
    return switch (request.function()) {
      case TUTOR -> respondAsTutor(request);
      case EVALUATOR -> respondAsEvaluator(request);
      default ->
          throw new UnsupportedOperationException(
              "El fake todavia no simula la funcion " + request.function());
    };
  }

  private String respondAsTutor(ModelInvocationRequest request) {
    String question = studentQuestion(request.userPrompt());
    String subject =
        question.isEmpty() ? "resolverlo" : "resolver \"" + firstWords(question, 12) + "\"";
    return "¿Que estructura o patron te ayudaria a "
        + subject
        + " sin escribir todavia el codigo completo? Contame que probaste hasta ahora.";
  }

  private String studentQuestion(String userPrompt) {
    String text = userPrompt == null ? "" : userPrompt.replace("\r\n", "\n");
    int marker = text.indexOf("PREGUNTA ACTUAL DEL ALUMNO");
    int lineEnd = marker < 0 ? -1 : text.indexOf('\n', marker);
    if (lineEnd < 0) {
      return "";
    }
    return text
        .substring(lineEnd + 1)
        .split("\\n[ \\t]*\\n", 2)[0]
        .replaceAll("</?[\\p{L}_]+>", " ")
        .trim();
  }

  private String respondAsEvaluator(ModelInvocationRequest request) {
    int seed = (request.userPrompt() == null ? "" : request.userPrompt()).hashCode();
    List<String> keys = new ArrayList<>();
    Matcher m = DIMENSION_LINE.matcher(request.systemPrompt() != null ? request.systemPrompt() : "");
    while (m.find()) {
      keys.add(m.group(1));
    }
    if (keys.isEmpty()) {
      keys = List.of("autonomy", "clarity", "progression", "compliance", "efficiency");
    }
    StringBuilder json = new StringBuilder("{");
    for (int i = 0; i < keys.size(); i++) {
      json.append("\"").append(keys.get(i)).append("\":").append(scoreFrom(seed, i));
      if (i < keys.size() - 1) json.append(",");
    }
    String systemPrompt = request.systemPrompt() == null ? "" : request.systemPrompt();
    if (systemPrompt.contains("\"justification\"")) {
      // Nota explicada de producción (US #4423): justificación por dimensión y confianza.
      json.append(",\"justification\":{");
      for (int i = 0; i < keys.size(); i++) {
        json.append("\"").append(keys.get(i)).append("\":\"Justificación fake de ")
            .append(keys.get(i)).append(".\"");
        if (i < keys.size() - 1) json.append(",");
      }
      json.append("},\"confidence\":0.8");
    }
    json.append("}");
    return json.toString();
  }

  private int scoreFrom(int seed, int dimensionIndex) {
    int mixed = Math.abs(seed * 31 + dimensionIndex * 17);
    return 55 + (mixed % 41);
  }

  private String firstWords(String text, int count) {
    String[] words = text.trim().split("\\s+");
    int limit = Math.min(count, words.length);
    return String.join(" ", Arrays.asList(words).subList(0, limit));
  }
}