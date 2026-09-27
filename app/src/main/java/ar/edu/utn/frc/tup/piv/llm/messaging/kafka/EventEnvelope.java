package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

import java.time.OffsetDateTime;
import java.util.UUID;

/** @param <T> tipo del payload del evento
 * @param eventId identificador único del evento
 * @param eventType tipo/nombre del evento, según el estándar de plataforma
 * @param timestamp momento en que ocurrió el evento
 * @param producer nombre del microservicio productor
 * @param payload cuerpo del evento */
public record EventEnvelope<T>(
    UUID eventId, String eventType, OffsetDateTime timestamp, String producer, T payload) { }
