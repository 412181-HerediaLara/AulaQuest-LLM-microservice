import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

/**
 * Puente HTTP mínimo entre el navegador y el broker Kafka local, SOLO para la demo del evaluador
 * (labs/html/evaluador-demo). El navegador no puede publicar en Kafka y el evaluador se dispara por el
 * evento ATTEMPT_CLOSED; este puente publica lo que la página le pide y lee lo que hay en el tópico.
 *
 * <p>No es parte del servicio ni del contrato: no se publica puerto al host (solo lo alcanza el
 * nginx de la demo, que escucha en loopback) y solo opera sobre el tópico {@code llm.events}.
 *
 * <p>Se compila en el Dockerfile contra los jars de la imagen apache/kafka, así que no agrega
 * ninguna dependencia al pom.xml.
 *
 * <p>Endpoints:
 * <ul>
 *   <li>{@code GET /health}</li>
 *   <li>{@code POST /publish} con {@code {"key":"opcional","headers":{"h":"v"},"value":"texto crudo"}}</li>
 *   <li>{@code GET /events?q=<uuid>} devuelve {@code {"truncated":false,"events":[...]}} con los
 *       mensajes del tópico que mencionan ese UUID (intento, cohorte, alumno o eventId); sin
 *       parámetro, los últimos 50. {@code truncated} avisa que la respuesta no trae todo: la
 *       lectura no llegó al final del tópico o quedaron mensajes fuera por el tope de cantidad</li>
 * </ul>
 */
public final class Bridge {
  private static final String TOPIC = "llm.events";
  private static final int MAX_BODY_BYTES = 64 * 1024;
  private static final int MAX_EVENTS = 200;
  private static final int MAX_UNFILTERED = 50;
  private static final long EVENTS_BUDGET_MS = 6000;
  private static final Pattern UUID =
      Pattern.compile("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
  // FAIL_ON_TRAILING_TOKENS: {"value":"x"} seguido de basura es un cuerpo inválido, no un JSON con sobras.
  private static final ObjectMapper JSON =
      new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  private final String bootstrap;
  private final KafkaProducer<String, String> producer;

  private Bridge(String bootstrapServers) {
    this.bootstrap = bootstrapServers;
    Properties p = new Properties();
    p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
    p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
    p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
    p.put(ProducerConfig.ACKS_CONFIG, "all");
    // Plazos cortos a propósito: si Kafka no responde, la página recibe un error en pocos segundos
    // en vez de quedarse colgada. Kafka exige delivery.timeout >= request.timeout (+ linger).
    p.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, "5000");
    p.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, "5000");
    p.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, "8000");
    this.producer = new KafkaProducer<>(p);
  }

  public static void main(String[] args) throws IOException {
    String bootstrap = System.getenv().getOrDefault("KAFKA_BOOTSTRAP", "kafka-local:29092");
    int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8081"));
    Bridge bridge = new Bridge(bootstrap);
    HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
    server.createContext("/health", ex -> bridge.handle(ex, bridge::health));
    server.createContext("/publish", ex -> bridge.handle(ex, bridge::publish));
    server.createContext("/events", ex -> bridge.handle(ex, bridge::events));
    server.setExecutor(Executors.newFixedThreadPool(4));
    server.start();
    System.out.println("evaluador-demo bridge en :" + port + " -> " + bootstrap + " (" + TOPIC + ")");
  }

  private interface Action {
    Object run(HttpExchange ex) throws Exception;
  }

  private void handle(HttpExchange ex, Action action) throws IOException {
    int status = 200;
    Object body;
    try {
      body = action.run(ex);
    } catch (BadRequest e) {
      status = 400;
      body = Map.of("error", e.getMessage());
    } catch (Exception e) {
      status = 502;
      body = Map.of("error", e.getClass().getSimpleName() + ": " + e.getMessage());
    }
    byte[] out = JSON.writeValueAsBytes(body);
    ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
    ex.getResponseHeaders().set("Cache-Control", "no-store");
    ex.sendResponseHeaders(status, out.length);
    ex.getResponseBody().write(out);
    ex.close();
  }

  private Object health(HttpExchange ex) {
    return Map.of("status", "UP", "topic", TOPIC);
  }

  private Object publish(HttpExchange ex) throws Exception {
    if (!"POST".equals(ex.getRequestMethod())) {
      throw new BadRequest("usar POST");
    }
    byte[] raw = ex.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
    if (raw.length > MAX_BODY_BYTES) {
      throw new BadRequest("el cuerpo supera " + MAX_BODY_BYTES + " bytes");
    }
    JsonNode req;
    try {
      req = JSON.readTree(raw);
    } catch (JsonProcessingException e) {
      // Un JSON mal formado es un error del cliente (400), no un fallo del puente ni de Kafka (502).
      throw new BadRequest("el cuerpo no es un JSON válido");
    }
    if (req == null || !req.hasNonNull("value") || !req.get("value").isTextual()) {
      throw new BadRequest("falta \"value\" (texto crudo del mensaje)");
    }
    String key = req.hasNonNull("key") ? req.get("key").asText() : null;
    List<Header> headers = new ArrayList<>();
    JsonNode hs = req.get("headers");
    if (hs != null && hs.isObject()) {
      hs.fields().forEachRemaining(e ->
          headers.add(new RecordHeader(e.getKey(), e.getValue().asText().getBytes(StandardCharsets.UTF_8))));
    }
    ProducerRecord<String, String> record =
        new ProducerRecord<>(TOPIC, null, null, key, req.get("value").asText(), headers);
    // Espera un poco más que delivery.timeout.ms (8 s) para ver el error real de Kafka y no el nuestro.
    RecordMetadata meta = producer.send(record).get(10, TimeUnit.SECONDS);
    return Map.of("topic", meta.topic(), "partition", meta.partition(), "offset", meta.offset());
  }

  /**
   * Lee {@code llm.events} desde el principio con un consumidor propio (sin group.id: no deja offsets
   * ni afecta a los consumidores reales) y devuelve los mensajes que mencionan el UUID pedido.
   *
   * <p>Corta cuando alcanza el final que tenía el tópico al empezar o a los 6 s, lo que ocurra
   * primero, para que la página nunca quede colgada. Los 6 s cuentan desde que entra el pedido e
   * incluyen las consultas de metadatos al broker. Con un tópico muy grande puede no llegar a los
   * últimos mensajes: en ese caso (o si quedaron mensajes fuera por el tope de cantidad) la respuesta
   * lleva {@code truncated = true}, para que quien la lea no confunda "no lo vi" con "no está".
   */
  private Object events(HttpExchange ex) throws Exception {
    String filterId = null;
    String query = ex.getRequestURI().getRawQuery();
    if (query != null) {
      for (String pair : query.split("&")) {
        int eq = pair.indexOf('=');
        if (eq > 0 && "q".equals(pair.substring(0, eq))) {
          filterId = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
        }
      }
    }
    if (filterId != null && !UUID.matcher(filterId).matches()) {
      throw new BadRequest("q debe ser un UUID (intento, cohorte, alumno o eventId)");
    }
    Properties p = new Properties();
    p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
    p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
    // Leer no debe crear el tópico: si todavía no existe, la respuesta es una lista vacía.
    p.put(ConsumerConfig.ALLOW_AUTO_CREATE_TOPICS_CONFIG, "false");
    p.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, "500");
    // Tope para las llamadas al broker que no reciben un plazo propio (p. ej. position()).
    p.put(ConsumerConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, "3000");
    p.put(ConsumerConfig.REQUEST_TIMEOUT_MS_CONFIG, "3000");
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(EVENTS_BUDGET_MS);
    ObjectNode out = JSON.createObjectNode();
    ArrayNode found = JSON.createArrayNode();
    boolean truncated = false;
    try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(p)) {
      List<PartitionInfo> infos = consumer.partitionsFor(TOPIC, remaining(deadline));
      if (infos == null || infos.isEmpty()) {
        out.put("truncated", false);
        out.set("events", found);
        return out;
      }
      List<TopicPartition> parts = new ArrayList<>();
      infos.forEach(i -> parts.add(new TopicPartition(i.topic(), i.partition())));
      consumer.assign(parts);
      consumer.seekToBeginning(parts);
      // Foto del final de cada partición al empezar: lo que se publique después no se espera.
      Map<TopicPartition, Long> end = consumer.endOffsets(parts, remaining(deadline));
      List<ObjectNode> matched = new ArrayList<>();
      while (System.nanoTime() < deadline && !caughtUp(consumer, parts, end)) {
        ConsumerRecords<String, String> batch = consumer.poll(Duration.ofMillis(300));
        for (ConsumerRecord<String, String> r : batch) {
          if (filterId != null && (r.value() == null || !r.value().contains(filterId))) {
            continue;
          }
          ObjectNode node = JSON.createObjectNode();
          node.put("partition", r.partition());
          node.put("offset", r.offset());
          node.put("timestamp", r.timestamp());
          node.put("key", r.key());
          Map<String, String> hmap = new HashMap<>();
          for (Header h : r.headers()) {
            hmap.put(h.key(), h.value() == null ? null : new String(h.value(), StandardCharsets.UTF_8));
          }
          node.set("headers", JSON.valueToTree(hmap));
          node.put("value", r.value());
          matched.add(node);
        }
      }
      // Sin filtro se devuelven los últimos 50; con filtro, hasta MAX_EVENTS de los que coinciden.
      int from = Math.max(0, matched.size() - (filterId == null ? MAX_UNFILTERED : MAX_EVENTS));
      matched.subList(from, matched.size()).forEach(found::add);
      // Incompleta si cortó el plazo antes del final, o si quedaron mensajes fuera por el tope.
      truncated = !caughtUp(consumer, parts, end) || from > 0;
    }
    out.put("truncated", truncated);
    out.set("events", found);
    return out;
  }

  /** Lo que queda del plazo del pedido, con un mínimo para que la llamada al broker no falle de entrada. */
  private static Duration remaining(long deadlineNanos) {
    return Duration.ofNanos(Math.max(TimeUnit.MILLISECONDS.toNanos(200), deadlineNanos - System.nanoTime()));
  }

  /** Indica si el consumidor ya leyó, en todas las particiones, hasta el final que había al empezar. */
  private static boolean caughtUp(KafkaConsumer<String, String> c, List<TopicPartition> parts,
      Map<TopicPartition, Long> end) {
    for (TopicPartition tp : parts) {
      if (c.position(tp) < end.getOrDefault(tp, 0L)) {
        return false;
      }
    }
    return true;
  }

  private static final class BadRequest extends RuntimeException {
    BadRequest(String message) {
      super(message);
    }
  }
}
