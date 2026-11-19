package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** B7: la decisión del árbitro se lee como {@code A}, {@code B} o {@code DOUBT}, también en las
 * filas guardadas cuando todavía decía {@code CHOSEN}. */
class TeamJsonTest {

  private static Map<String, Object> row(Map<String, Object> arbiter) {
    return Map.of("clarity", Map.of(
        "a", Map.of("level", "medium", "score", 60, "quote", "dijo algo"),
        "b", Map.of("level", "high", "score", 85, "quote", "dijo todo"),
        "arbiter", arbiter));
  }

  private static String decisionRead(Map<String, Object> arbiter) {
    return TeamJson.read(row(arbiter)).dimensions().get("clarity").arbiter().decision();
  }

  @Test
  void aStoredSideIsReadAsIs() {
    assertThat(decisionRead(Map.of("decision", "A", "rule", "R1", "reason", "Eligió el lado A"))).isEqualTo("A");
  }

  @Test
  void aLegacyChosenRowIsTranslatedToTheSideNamedInItsReason() {
    assertThat(decisionRead(Map.of("decision", "CHOSEN", "rule", "R1", "reason", "Eligió el lado B"))).isEqualTo("B");
  }

  @Test
  void aLegacyChosenRowWithoutALegibleSideKeepsItsValue() {
    assertThat(decisionRead(Map.of("decision", "CHOSEN", "rule", "R1", "reason", "otra cosa"))).isEqualTo("CHOSEN");
    assertThat(decisionRead(Map.of("decision", "CHOSEN", "rule", "R1"))).isEqualTo("CHOSEN");
  }

  @Test
  void aDoubtIsReadAsDoubt() {
    assertThat(decisionRead(Map.of("decision", "DOUBT", "reason", "las dos citas valen"))).isEqualTo("DOUBT");
  }

  @Test
  void theWrittenDecisionRoundTripsAsASide() {
    var team = TeamJson.read(row(Map.of("decision", "B", "rule", "R1", "reason", "Eligió el lado B")));
    var written = TeamJson.write(team);
    @SuppressWarnings("unchecked")
    var clarity = (Map<String, Object>) written.get("clarity");
    @SuppressWarnings("unchecked")
    var arbiter = (Map<String, Object>) clarity.get("arbiter");
    assertThat(arbiter).containsEntry("decision", "B");
  }
}
