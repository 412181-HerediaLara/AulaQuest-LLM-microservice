package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.ChatEvidenceReader;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ChatEvidenceReaderTest {

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void readsRoleContentTimeAndOutcomeOfEachTurn() {
    var transcript = mapper.createArrayNode();
    transcript.add(
        mapper.createObjectNode()
            .put("role", "student")
            .put("content", "hola")
            .put("at", "2026-10-18T10:00:00Z")
            .put("outcome", "completed"));
    transcript.add(mapper.createObjectNode().put("role", "tutor").put("content", "buenas"));

    var chat = ChatEvidenceReader.read(transcript);

    assertThat(chat.turns()).hasSize(2);
    assertThat(chat.turns().get(0).at()).isEqualTo(Instant.parse("2026-10-18T10:00:00Z"));
    assertThat(chat.turns().get(0).outcome()).isEqualTo("completed");
    assertThat(chat.turns().get(1).outcome()).isNull();
    assertThat(chat.turns().get(1).isTutor()).isTrue();
  }

  @Test
  void anOutcomeThatIsMissingMeansUsable() {
    var transcript = mapper.createArrayNode();
    transcript.add(mapper.createObjectNode().put("role", "STUDENT").put("content", "hola"));
    assertThat(ChatEvidenceReader.read(transcript).studentTurns()).hasSize(1);
  }

  @Test
  void aBadTimeIsIgnoredInsteadOfFailing() {
    var transcript = mapper.createArrayNode();
    transcript.add(
        mapper.createObjectNode().put("role", "student").put("content", "x").put("at", "ayer"));
    transcript.add(mapper.createObjectNode().put("role", "student").put("content", "y").put("at", 5));
    var chat = ChatEvidenceReader.read(transcript);
    assertThat(chat.turns()).hasSize(2);
    assertThat(chat.turns()).allMatch(turn -> turn.at() == null);
  }

  @Test
  void nothingUsableComesFromNullNonArraysOrNonObjectTurns() {
    assertThat(ChatEvidenceReader.read(null).turns()).isEmpty();
    assertThat(ChatEvidenceReader.read(mapper.createObjectNode()).turns()).isEmpty();
    var transcript = mapper.createArrayNode().add("texto suelto");
    assertThat(ChatEvidenceReader.read(transcript).turns()).isEmpty();
  }
}
