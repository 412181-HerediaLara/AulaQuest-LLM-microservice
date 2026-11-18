package ar.edu.utn.frc.tup.piv.llm.provider.codex;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class ChatGptCodexAutoConfigurationTest {
  @Test
  void registersTheAdapterBean() {
    var adapter = new ChatGptCodexAutoConfiguration().chatGptCodexProviderAdapter(new ObjectMapper());

    assertThat(adapter).isNotNull();
    assertThat(adapter.descriptor().key()).isEqualTo("chatgpt-codex");
  }
}
