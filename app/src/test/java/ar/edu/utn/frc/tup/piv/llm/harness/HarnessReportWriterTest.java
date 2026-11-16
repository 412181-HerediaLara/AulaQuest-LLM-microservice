package ar.edu.utn.frc.tup.piv.llm.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HarnessReportWriterTest {

  @Test
  void rendersOneRowPerVariantWithUpperBoundsAndCauses() {
    var variant = new HarnessReportWriter.VariantResult(
        "qwen3.8-flash | anclas=si | skills=no",
        300,
        Map.of("timeout", 0),
        0,
        List.of(Duration.ofSeconds(20), Duration.ofSeconds(24), Duration.ofSeconds(30)),
        4500,
        120000);

    String report = HarnessReportWriter.render("Medición WS-J", List.of(variant));

    assertTrue(report.startsWith("# Medición WS-J"));
    assertTrue(report.contains("| qwen3.8-flash | anclas=si | skills=no | 300 | 0 | 0.99 % | 0 | 0.99 %"),
        report);
    assertTrue(report.contains("- qwen3.8-flash | anclas=si | skills=no: {timeout=0}"), report);
  }

  @Test
  void percentileUsesNearestRank() {
    List<Duration> durations = List.of(
        Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(20));

    assertEquals(Duration.ofSeconds(20),
        HarnessReportWriter.percentile(durations, 0.50));
    assertEquals(Duration.ofSeconds(30),
        HarnessReportWriter.percentile(durations, 0.95));
    assertEquals(Duration.ZERO, HarnessReportWriter.percentile(List.of(), 0.5));
  }
}
