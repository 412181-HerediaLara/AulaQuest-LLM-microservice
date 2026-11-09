package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.CorpusOverlap;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Siembra la versión 1 del corpus de moderación (MOD-H09) desde los dos
 * {@code .jsonl} de {@code moderation/seed/}. Es idempotente: un caso que ya
 * existe no se toca ni se vuelve a auditar, así que dos instancias que
 * arrancan a la vez no duplican nada. Solo registra cantidades, nunca texto.
 */
@Component
@Profile({"dev", "demo", "workbench", "test"})
@Order(1)
public class ModerationCorpusSeeder implements ApplicationRunner {

    /** Versión del corpus que corresponde a la semilla. */
    static final int SEED_VERSION = 1;

    /** Registro de arranque. */
    private static final Logger LOG =
            LoggerFactory.getLogger(ModerationCorpusSeeder.class);

    /** Motivo que queda en la auditoría de la semilla. */
    private static final String SEED_REASON = "seed v1 from jsonl";

    /** Inserta un caso; si ya existe no devuelve nada. */
    private static final String INSERT_CASE = """
            insert into llm.moderation_corpus_cases (organization_id, case_ref, dataset,
              candidate, candidate_normalized, context, category,
              expected_severity, expected_block, doubtful, notes,
              second_annotation)
            values (?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?)
            on conflict (organization_id, dataset, case_ref) do nothing
            returning id
            """;

    /** Registra la semilla de un caso en la auditoría. */
    private static final String INSERT_AUDIT = """
            insert into llm.moderation_corpus_audit (organization_id, corpus_version, action,
              case_id, case_ref, dataset, reason, after_data)
            values (?, ?, 'SEED', ?, ?, ?, ?, ?::jsonb)
            """;

    /** Acceso a la base. */
    private final JdbcTemplate jdbc;

    /** Lectura de cada línea del archivo. */
    private final ObjectMapper mapper;

    /** Caso y auditoría de la semilla se guardan juntos o no se guardan. */
    private final TransactionTemplate transaction;

    /** Organización a la que pertenece lo que se siembra. */
    private final OrganizationScopeContext organizations;

    /** Organización sembrada: {@code DEV_ORGANIZATION_ID}, sin default. */
    private final UUID seedOrganization;

    /** Crea la semilla.
     * @param jdbcParam acceso a la base
     * @param mapperParam lector de JSON
     * @param txManager administrador de transacciones
     * @param organizationsParam contexto de organización
     * @param seedOrganizationParam organización que recibe la semilla */
    public ModerationCorpusSeeder(JdbcTemplate jdbcParam,
            ObjectMapper mapperParam, PlatformTransactionManager txManager,
            OrganizationScopeContext organizationsParam,
            @Value("${DEV_ORGANIZATION_ID}") UUID seedOrganizationParam) {
        this.organizations = organizationsParam;
        this.seedOrganization = seedOrganizationParam;
        this.jdbc = jdbcParam;
        this.mapper = mapperParam;
        this.transaction = new TransactionTemplate(txManager);
    }

    /**
     * Siembra al arrancar.
     *
     * @param args argumentos de arranque (no se usan)
     */
    @Override
    public void run(ApplicationArguments args) {
        try (var ignored = organizations.bindOrganization(seedOrganization)) {
            int calibration = seed("CALIBRATION", "calibration-set.jsonl");
            int golden = seed("GOLDEN", "golden-set.jsonl");
            LOG.info("Moderation corpus seed v{}: {} calibration and {} golden "
                    + "cases inserted", SEED_VERSION, calibration, golden);
        }
    }

    /**
     * Siembra un set.
     *
     * @param dataset CALIBRATION o GOLDEN
     * @param file nombre del archivo dentro de {@code moderation/seed/}
     * @return cantidad de casos que no existían y se insertaron
     */
    int seed(String dataset, String file) {
        List<String> lines = readLines(file);
        Integer inserted = transaction.execute(status -> {
            int count = 0;
            for (String line : lines) {
                count += insert(dataset, line);
            }
            return count;
        });
        return inserted == null ? 0 : inserted;
    }

    private int insert(String dataset, String line) {
        JsonNode row = parse(line);
        String ref = row.get("id").asText();
        String candidate = row.get("candidate").asText();
        List<UUID> ids = jdbc.queryForList(INSERT_CASE, UUID.class, organizations.organizationForWrite(), ref,
                dataset, candidate, CorpusOverlap.normalize(candidate),
                row.get("context").toString(), row.get("category").asText(),
                row.get("expected_severity").asText(),
                row.get("expected_block").asBoolean(),
                row.path("doubtful").asBoolean(false),
                text(row, "notes"), text(row, "second_annotation"));
        if (ids.isEmpty()) {
            backfillSecondAnnotation(dataset, ref, row);
            return 0;
        }
        jdbc.update(INSERT_AUDIT, organizations.organizationForWrite(), SEED_VERSION, ids.get(0), ref, dataset,
                SEED_REASON, line);
        return 1;
    }

    /** Completa la segunda anotación de un caso sembrado sin ella.
     * @param dataset set del caso
     * @param ref referencia del caso
     * @param row línea del archivo; nunca pisa un valor ya cargado */
    private void backfillSecondAnnotation(String dataset, String ref,
            JsonNode row) {
        String second = text(row, "second_annotation");
        if (second != null) {
            jdbc.update("""
                    update llm.moderation_corpus_cases
                    set second_annotation = ?
                    where organization_id = ? and dataset = ? and case_ref = ?
                      and second_annotation is null
                    """, second, organizations.organizationForWrite(), dataset, ref);
        }
    }

    private static String text(JsonNode row, String field) {
        return row.hasNonNull(field) ? row.get(field).asText() : null;
    }

    private JsonNode parse(String line) {
        try {
            return mapper.readTree(line);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static List<String> readLines(String file) {
        ClassPathResource resource =
                new ClassPathResource("moderation/seed/" + file);
        try (InputStream in = resource.getInputStream();
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(in, StandardCharsets.UTF_8))) {
            return reader.lines().filter(l -> !l.isBlank()).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
