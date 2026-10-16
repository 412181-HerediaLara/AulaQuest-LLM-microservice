package ar.edu.utn.frc.tup.piv.llm.adapter.out.tokenizer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ContextBudgetEstimator;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContextBudget;
import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingRegistry;
import com.knuddels.jtokkit.api.EncodingType;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Java-only tokenizer; unknown provider models use a deterministic UTF-8 fallback. */
@Component
public final class JtokkitContextBudgetEstimator implements ContextBudgetEstimator {
  /** Approximate code point group size. */
  private static final int FALLBACK_TOKEN_GROUP = 4;
  /** Rounding offset for approximate count. */
  private static final int FALLBACK_ROUNDING = 3;
  /** Registry containing the Java BPE encodings. */
  private final EncodingRegistry registry;

  /** Creates the tokenizer adapter with bundled encodings. */
  public JtokkitContextBudgetEstimator() {
    registry = Encodings.newDefaultEncodingRegistry();
  }

  /** {@inheritDoc} */
  @Override
  public SkillContextBudget estimate(String model, Map<String, String> components,
      long limitTokens) {
    Encoding encoding = registry.getEncoding(EncodingType.CL100K_BASE);
    boolean exact = model != null && (model.contains("gpt-4") || model.contains("gpt-3.5")
        || model.contains("gpt-oss"));
    Map<String, Long> counts = new LinkedHashMap<>();
    long total = 0;
    for (Map.Entry<String, String> component : components.entrySet()) {
      long count = exact ? encoding.encode(component.getValue()).size()
          : fallback(component.getValue());
      counts.put(component.getKey(), count);
      total += count;
    }
    return new SkillContextBudget(model, total, limitTokens, counts, exact);
  }

  private long fallback(String value) {
    return value == null || value.isBlank() ? 0
        : (value.codePointCount(0, value.length()) + FALLBACK_ROUNDING)
            / FALLBACK_TOKEN_GROUP;
  }
}
