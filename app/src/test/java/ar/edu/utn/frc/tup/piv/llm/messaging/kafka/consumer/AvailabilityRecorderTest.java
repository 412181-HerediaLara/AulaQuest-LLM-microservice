package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.MaterialSectionPort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** La ventana de disponibilidad por sección se guarda desde el material publicado y
 * desde el evento dedicado (V259, SDD 18). */
class AvailabilityRecorderTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final MaterialSectionPort port = mock(MaterialSectionPort.class);

  private JsonNode json(String text) throws Exception {
    return mapper.readTree(text);
  }

  @Test
  void guardaLaVentanaDelMaterialPublicado() throws Exception {
    UUID cohort = UUID.randomUUID();
    UUID section = UUID.randomUUID();
    new AvailabilityRecorder(port).recordFromMaterial(
        json("{\"course_section_id\":\"" + section + "\",\"available_from\":\"2026-03-01T00:00:00Z\","
            + "\"available_until\":\"2026-03-15T00:00:00Z\"}"),
        cohort.toString(), UUID.randomUUID().toString());

    verify(port).putWindow(cohort, section,
        Instant.parse("2026-03-01T00:00:00Z"), Instant.parse("2026-03-15T00:00:00Z"));
  }

  @Test
  void sinVentanaNoTocaElPuerto() throws Exception {
    new AvailabilityRecorder(port).recordFromMaterial(
        json("{\"course_section_id\":\"" + UUID.randomUUID() + "\"}"),
        UUID.randomUUID().toString(), UUID.randomUUID().toString());

    verifyNoInteractions(port);
  }

  @Test
  void sinPuertoNoFalla() throws Exception {
    new AvailabilityRecorder(null).recordSectionChanged(
        json("{\"section_id\":\"" + UUID.randomUUID() + "\"}"), UUID.randomUUID().toString());

    verify(port, never()).putWindow(any(), any(), any(), any());
  }

  @Test
  void ventanaInvalidaSeIgnora() throws Exception {
    UUID section = UUID.randomUUID();
    new AvailabilityRecorder(port).recordFromMaterial(
        json("{\"course_section_id\":\"" + section + "\",\"available_from\":\"no-es-fecha\"}"),
        UUID.randomUUID().toString(), UUID.randomUUID().toString());

    verify(port, never()).putWindow(any(), any(), any(), any());
  }
}
