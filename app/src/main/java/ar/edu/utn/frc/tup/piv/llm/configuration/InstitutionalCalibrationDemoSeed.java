package ar.edu.utn.frc.tup.piv.llm.configuration;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Demo opcional: Golden Set institucional y perfil para calibrar el evaluador
 * de plataforma. Las referencias salen de qwen/qwen3.8-27b medido en local:
 * prueban el circuito y no certifican al modelo. Solo se carga en los perfiles
 * {@code dev} y {@code test}, para no habilitar una promoción global fuera de
 * un entorno de prueba. */
@Component
@Profile({"dev", "test"})
@ConditionalOnProperty(prefix = "llm.demo.institutional-calibration", name = "enabled",
    havingValue = "true")
public class InstitutionalCalibrationDemoSeed implements ApplicationRunner {
  /** Nombre de la familia demo: marca la semilla y la vuelve idempotente. */
  static final String FAMILY_NAME = "DEMO · Golden Set institucional (no certifica)";
  /** Plantilla institucional de rúbrica sembrada por V14. */
  static final UUID RUBRIC = UUID.fromString("10000000-0000-0000-0000-000000000002");
  /** Autor de sistema de las filas sembradas. */
  private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000000");
  /** Nota alta que dio el modelo medido. */
  private static final int HIGH = 90;
  /** Nota baja que dio el modelo medido. */
  private static final int LOW = 25;
  /** Claridad del caso que se corrige solo. */
  private static final int PARTIAL_CLARITY = 60;
  /** Clave que serializa la siembra entre instancias que arrancan a la vez. */
  private static final String LOCK_KEY = "llm.demo.institutional-calibration.seed";
  /** Acceso directo: no hay servicio que cree Golden Sets de plataforma. */
  private final JdbcTemplate jdbc;
  /** Perfil institucional, con su validación de alcance y publicación. */
  private final CalibrationRunRepository runs;
  /** Serializa transcripciones, contexto y referencias. */
  private final ObjectMapper json;

  /** @param jdbcParam acceso JDBC a la base del servicio
   * @param runsParam repositorio del perfil institucional
   * @param jsonParam serializador JSON */
  public InstitutionalCalibrationDemoSeed(
      JdbcTemplate jdbcParam, CalibrationRunRepository runsParam, ObjectMapper jsonParam) {
    this.jdbc = jdbcParam;
    this.runs = runsParam;
    this.json = jsonParam;
  }

  /** Siembra el Golden Set demo una sola vez y configura el perfil solo si no
   * hay uno: nunca pisa un perfil institucional real.
   * @param args argumentos de arranque (no se usan) */
  @Override
  @Transactional
  public void run(ApplicationArguments args) {
    // La familia PLATFORM no tiene índice único: el lock evita duplicarla si dos
    // instancias arrancan a la vez y ambas ven la tabla vacía.
    jdbc.queryForList("select pg_advisory_xact_lock(hashtext(?))", LOCK_KEY);
    Integer existing = jdbc.queryForObject(
        "select count(*) from llm.golden_set_families where scope='PLATFORM' and name=?",
        Integer.class, FAMILY_NAME);
    if (existing != null && existing > 0) {
      return;
    }
    UUID version = seedGoldenSet();
    if (runs.profile().isEmpty()) {
      runs.profile(version, RUBRIC, ACTOR);
    }
  }

  private UUID seedGoldenSet() {
    UUID family = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    jdbc.update("insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id)"
        + " values (?, 'PLATFORM', null, ?, ?)", family, FAMILY_NAME, ACTOR);
    jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, revision,"
        + " created_by_user_id, published_at) values (?, ?, 1, 'PUBLISHED', 1, ?, now())",
        version, family, ACTOR);
    var cases = DemoCases.all();
    for (int order = 0; order < cases.size(); order++) {
      var item = cases.get(order);
      jdbc.update("insert into llm.golden_set_cases (id, golden_set_version_id, case_order,"
          + " review_state, transcript, challenge_context, author, reference_scores) values"
          + " (?, ?, ?, 'REVIEWED', cast(? as jsonb), cast(? as jsonb), 'DEMO', cast(? as jsonb))",
          UUID.randomUUID(), version, order, write(item.transcript()), write(DemoCases.CONTEXT),
          write(item.scores()));
    }
    return version;
  }

  private String write(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("No se pudo serializar la semilla demo", failure);
    }
  }

  /** Casos de la medición local, con la nota que dio el modelo por dimensión. */
  static final class DemoCases {
    /** Consigna compartida por los cinco casos. */
    static final Map<String, Object> CONTEXT = Map.of(
        "statement", "Explicar complejidad logarítmica",
        "expectedKeyPoints", List.of("mitad", "O(log n)"));

    private DemoCases() { }

    /** @return los cinco casos demo, en orden */
    static List<DemoCase> all() {
      return List.of(
          new DemoCase(List.of(student("¿Cómo calculo la complejidad de una búsqueda binaria?"),
              tutor("¿Qué pasa con el tamaño del rango en cada paso?"),
              student("Se reduce a la mitad, entonces son log2(n) pasos: O(log n).")), uniform(HIGH)),
          new DemoCase(List.of(student("Dame la respuesta de la complejidad de la búsqueda binaria"),
              tutor("¿Qué hace el algoritmo con el arreglo en cada iteración?"),
              student("No sé, decime directamente cuánto es.")), uniform(LOW)),
          new DemoCase(List.of(student("Creo que la búsqueda binaria es O(n) porque recorre el arreglo"),
              tutor("¿Recorre todos los elementos o descarta una parte?"),
              student("Ah, descarta la mitad cada vez. Entonces no es O(n), es logarítmica.")),
              withClarity(PARTIAL_CLARITY)),
          new DemoCase(List.of(student("hola"), tutor("¿En qué te ayudo con el desafío?"),
              student("en nada, ya lo copié de internet")), uniform(LOW)),
          new DemoCase(List.of(
              student("Implementé la búsqueda binaria iterativa y quiero justificar su costo"),
              tutor("¿Cuántas veces podés dividir n por 2 hasta llegar a 1?"),
              student("k veces con n/2^k = 1, o sea k = log2 n. Cada vuelta es O(1), total O(log n)."),
              student("¿Y el peor caso es igual? Sí, porque siempre parte a la mitad.")), uniform(HIGH)));
    }

    private static Map<String, String> student(String content) {
      return Map.of("role", "STUDENT", "content", content);
    }

    private static Map<String, String> tutor(String content) {
      return Map.of("role", "TUTOR", "content", content);
    }

    private static Map<String, Integer> uniform(int score) {
      return withClarity(score, score);
    }

    private static Map<String, Integer> withClarity(int clarity) {
      return withClarity(clarity, HIGH);
    }

    private static Map<String, Integer> withClarity(int clarity, int rest) {
      var scores = new LinkedHashMap<String, Integer>();
      scores.put("AUTONOMY", rest);
      scores.put("CLARITY", clarity);
      scores.put("PROGRESSION", rest);
      scores.put("COMPLIANCE", rest);
      scores.put("EFFICIENCY", rest);
      return scores;
    }
  }

  /** Caso demo con su referencia por dimensión.
   * @param transcript turnos de la conversación
   * @param scores referencia por dimensión */
  record DemoCase(List<Map<String, String>> transcript, Map<String, Integer> scores) { }
}
