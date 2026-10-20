package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class DiscoveryAllowlistTest {
  @Test
  void withoutAnAllowlistEveryModelIsOffered() {
    var allowlist = new DiscoveryAllowlist(List.of("", " "));

    assertThat(allowlist.allowed("anything/goes")).isTrue();
    assertThat(allowlist.allowed(null)).isTrue();
  }

  @Test
  void theAllowlistIgnoresCaseAndTheModelsPrefix() {
    var allowlist = new DiscoveryAllowlist(List.of("openai/gpt-oss-120b", " Gemini-2.5-Flash "));

    assertThat(allowlist.allowed("OpenAI/GPT-OSS-120B")).isTrue();
    assertThat(allowlist.allowed("models/gemini-2.5-flash")).isTrue();
    assertThat(allowlist.allowed("models/gemini-2.5-pro")).isFalse();
    assertThat(allowlist.allowed("openai/gpt-4o")).isFalse();
    assertThat(allowlist.allowed(null)).isFalse();
  }

  @Test
  void aPaidEntryAlsoAllowsItsFreeVariantButNotTheOtherWayAround() {
    var allowlist = new DiscoveryAllowlist(
        List.of("openai/gpt-oss-120b", "meta-llama/llama-3.3-70b-instruct:free"));

    assertThat(allowlist.allowed("openai/gpt-oss-120b:free")).isTrue();
    assertThat(allowlist.allowed("meta-llama/llama-3.3-70b-instruct:FREE")).isTrue();
    assertThat(allowlist.allowed("meta-llama/llama-3.3-70b-instruct")).isFalse();
  }
}
