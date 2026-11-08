package ar.edu.utn.frc.tup.piv.llm.provider;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderErrorExcerpt;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureNormalizer;
import org.junit.jupiter.api.Test;

/** The only provider error text that leaves an adapter is bounded and redacted. */
class ProviderErrorExcerptTest {
  /** Shape of the Groq on_demand TPM rejection seen on 2026-11-05 (synthetic ids). */
  private static final String GROQ_413 = "type=tokens; code=rate_limit_exceeded; message=Request too large for model "
      + "`openai/gpt-oss-20b` in organization `org_01abcdefghijklmnop` service tier `on_demand` on tokens per "
      + "minute (TPM): Limit 8000, Requested 8188, please reduce your message size and try again. Need more "
      + "tokens? Upgrade to Dev Tier today at https://console.groq.com/settings/billing";

  @Test
  void keepsTheSizeNumbersAndModelButRedactsAccountIdsAndUrls() {
    String excerpt = ProviderErrorExcerpt.sanitize(GROQ_413);

    assertThat(excerpt).contains("type=tokens", "code=rate_limit_exceeded", "`openai/gpt-oss-20b`",
        "Limit 8000, Requested 8188");
    assertThat(excerpt).doesNotContain("org_01abcdefghijklmnop", "https://", "console.groq.com");
    assertThat(excerpt.length()).isLessThanOrEqualTo(ProviderErrorExcerpt.MAX_LENGTH);
  }

  @Test
  void redactsKeysEmailsAndOpaqueTokensAndFlattensLines() {
    String excerpt = ProviderErrorExcerpt.sanitize(
        "bad key gsk_abcdefghijklmnopqrstuv for ops@example.com\nnext\ttoken "
            + "a".repeat(40) + " sk-proj-abcdefghijklmnop");

    assertThat(excerpt).doesNotContain("gsk_abcdefghijklmnopqrstuv", "ops@example.com", "a".repeat(40),
        "sk-proj-abcdefghijklmnop", "\n", "\t");
    assertThat(excerpt).contains("[redacted]", "next token");
  }

  @Test
  void blankOrNullKeepsNothingAndLongTextIsCut() {
    assertThat(ProviderErrorExcerpt.sanitize(null)).isNull();
    assertThat(ProviderErrorExcerpt.sanitize(" \n ")).isNull();
    assertThat(ProviderErrorExcerpt.sanitize("word ".repeat(200))).hasSize(ProviderErrorExcerpt.MAX_LENGTH);
  }

  @Test
  void http413IsRequestTooLargeAndTheNormalizerKeepsTheAdapterDiagnostic() {
    assertThat(ProviderFailure.http(413).category()).isEqualTo(ProviderFailureCategory.REQUEST_TOO_LARGE);
    assertThat(ProviderFailure.http(413).httpStatus()).isEqualTo(413);
    var adapter = new ProviderException("PROVIDER_HTTP_413", "safe", null, ProviderFailure.http(413),
        ProviderErrorExcerpt.sanitize(GROQ_413));

    var normalized = ProviderFailureNormalizer.normalize("safe", new RuntimeException("wrapper", adapter),
        cause -> cause instanceof ProviderException provider ? provider.metadata() : ProviderFailure.UNKNOWN);

    assertThat(normalized.code()).isEqualTo("PROVIDER_INVOCATION_FAILED");
    assertThat(normalized.category()).isEqualTo(ProviderFailureCategory.REQUEST_TOO_LARGE);
    assertThat(normalized.diagnostic()).contains("Requested 8188");
    assertThat(ProviderException.diagnosticOf(new IllegalStateException(normalized))).isEqualTo(normalized.diagnostic());
    assertThat(ProviderException.diagnosticOf(new IllegalStateException("none"))).isNull();
    assertThat(new ProviderException("X", "safe", null, ProviderFailure.UNKNOWN).diagnostic()).isNull();
  }
}
