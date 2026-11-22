package ar.edu.utn.frc.tup.piv.llm.adapter.out.tokenizer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ContextBudgetEstimator;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillContextBudget;
import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingRegistry;
import com.knuddels.jtokkit.api.EncodingType;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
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
  /** Identifier of the exact BPE encoding used for the supported models. */
  static final String EXACT_TOKENIZER_ID = "jtokkit:cl100k_base";
  /** Identifier of the deterministic fallback used for the remaining models. */
  static final String FALLBACK_TOKENIZER_ID = "utf8-codepoint/4";
  /** Ordinary content BPE, not an implementation of Harmony framing. */
  static final String HARMONY_ESTIMATE_ID = "jtokkit:o200k_base:ordinary";
  /** Model name fragments the exact BPE encoding actually covers. */
  private static final Set<String> EXACT_MODEL_FRAGMENTS = Set.of("gpt-4", "gpt-3.5");

  /** Creates the tokenizer adapter with bundled encodings. */
  public JtokkitContextBudgetEstimator() {
    registry = Encodings.newDefaultEncodingRegistry();
  }

  /** {@inheritDoc} */
  @Override
  public SkillContextBudget estimate(String model, Map<String, String> components,
      long limitTokens) {
    Encoding encoding = registry.getEncoding(harmony(model) ? EncodingType.O200K_BASE : EncodingType.CL100K_BASE);
    boolean exact = countsExactly(model);
    Map<String, Long> counts = new LinkedHashMap<>();
    long total = 0;
    for (Map.Entry<String, String> component : components.entrySet()) {
      long count = exact ? encoding.encode(component.getValue()).size()
          : harmony(model) ? ordinary(encoding, component.getValue()) : fallback(component.getValue());
      counts.put(component.getKey(), count);
      total += count;
    }
    return new SkillContextBudget(model, total, limitTokens, counts, exact);
  }

  /** {@inheritDoc} */
  @Override
  public String tokenizerIdFor(String model) {
    return countsExactly(model) ? EXACT_TOKENIZER_ID
        : harmony(model) ? HARMONY_ESTIMATE_ID : FALLBACK_TOKENIZER_ID;
  }

  /** {@inheritDoc} */
  @Override
  public Set<String> supportedTokenizerIds() {
    return Set.of(EXACT_TOKENIZER_ID, HARMONY_ESTIMATE_ID, FALLBACK_TOKENIZER_ID);
  }

  private static boolean countsExactly(String model) {
    return model != null && EXACT_MODEL_FRAGMENTS.stream().anyMatch(model::contains);
  }

  private static boolean harmony(String model) {
    return model != null && model.contains("gpt-oss");
  }

  private static long ordinary(Encoding encoding, String value) {
    return value == null ? 0 : encoding.countTokensOrdinary(value);
  }

  private long fallback(String value) {
    return value == null || value.isBlank() ? 0
        : (value.codePointCount(0, value.length()) + FALLBACK_ROUNDING)
            / FALLBACK_TOKEN_GROUP;
  }
}
