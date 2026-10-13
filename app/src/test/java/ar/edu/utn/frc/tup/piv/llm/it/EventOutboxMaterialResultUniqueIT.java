package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventOutboxRepository;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.MaterialIndexedPayload;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

/** #7611 con Postgres real: el índice único parcial del outbox (V98) rechaza un
 * segundo resultado terminal para el mismo material y versión, y el insert del
 * repositorio lo ignora con {@code ON CONFLICT DO NOTHING}. */
@DisplayName("Outbox · #7611 — Un único resultado terminal por material y versión")
class EventOutboxMaterialResultUniqueIT extends AbstractIntegrationIT {

  @Autowired private EventOutboxRepository outbox;

  private final String materialId = UUID.randomUUID().toString();
  private final UUID cohortId = UUID.randomUUID();

  @Test
  @DisplayName("El índice único parcial rechaza un segundo resultado igual")
  void theUniqueIndexRejectsASecondResultForTheSameMaterialAndVersion() {
    insertRawMaterialIndexed();

    assertThatThrownBy(this::insertRawMaterialIndexed)
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("El insert del repositorio ignora el duplicado por ON CONFLICT")
  void theRepositoryInsertIgnoresADuplicateResult() {
    MaterialIndexedPayload payload = new MaterialIndexedPayload(materialId, 1, cohortId, 3);
    outbox.insert(envelope(payload), "llm.events", materialId, "req-1", "trace-1");
    outbox.insert(envelope(payload), "llm.events", materialId, "req-1", "trace-1");

    assertThat(materialIndexedRows()).isEqualTo(1);
  }

  @Test
  @DisplayName("Un event_id repetido de un resultado de material no se traga (la PK ya no está bajo DO NOTHING)")
  void aRepeatedEventIdOnAMaterialResultIsNotSwallowed() {
    UUID eventId = UUID.randomUUID();
    EventEnvelope<MaterialIndexedPayload> first =
        new EventEnvelope<>(
            eventId,
            "MATERIAL_INDEXED",
            OffsetDateTime.now(),
            "tema-07-llm-service",
            new MaterialIndexedPayload(materialId, 1, cohortId, 3));
    outbox.insert(first, "llm.events", materialId, "req-1", "trace-1");

    // Mismo event_id pero otro material: solo puede chocar la PK, que ya no se ignora.
    EventEnvelope<MaterialIndexedPayload> again =
        new EventEnvelope<>(
            eventId,
            "MATERIAL_INDEXED",
            OffsetDateTime.now(),
            "tema-07-llm-service",
            new MaterialIndexedPayload(UUID.randomUUID().toString(), 1, cohortId, 3));

    assertThatThrownBy(
            () -> outbox.insert(again, "llm.events", UUID.randomUUID().toString(), "req-2", "trace-2"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("Un event_id repetido de un evento que no es de material tampoco se traga")
  void aRepeatedEventIdOnANonMaterialEventIsNotSwallowed() {
    UUID eventId = UUID.randomUUID();
    String key = UUID.randomUUID().toString();
    EventEnvelope<String> first =
        new EventEnvelope<>(
            eventId, "SCORE_CALCULATED", OffsetDateTime.now(), "tema-07-llm-service", "{}");
    outbox.insert(first, "llm.events", key, "req-1", "trace-1");

    EventEnvelope<String> again =
        new EventEnvelope<>(
            eventId, "SCORE_CALCULATED", OffsetDateTime.now(), "tema-07-llm-service", "{}");

    assertThatThrownBy(() -> outbox.insert(again, "llm.events", key, "req-2", "trace-2"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private EventEnvelope<MaterialIndexedPayload> envelope(MaterialIndexedPayload payload) {
    return new EventEnvelope<>(
        UUID.randomUUID(), "MATERIAL_INDEXED", OffsetDateTime.now(), "tema-07-llm-service", payload);
  }

  private void insertRawMaterialIndexed() {
    jdbc.update(
        "insert into llm.event_outbox (event_id, topic, message_key, event_type, producer,"
            + " occurred_at, payload) values (?, 'llm.events', ?, 'MATERIAL_INDEXED',"
            + " 'tema-07-llm-service', now(), ?::jsonb)",
        UUID.randomUUID(),
        materialId,
        "{\"material_id\":\"" + materialId + "\",\"version\":1}");
  }

  private int materialIndexedRows() {
    return jdbc.queryForObject(
        "select count(*) from llm.event_outbox"
            + " where message_key = ? and event_type = 'MATERIAL_INDEXED'",
        Integer.class,
        materialId);
  }
}
