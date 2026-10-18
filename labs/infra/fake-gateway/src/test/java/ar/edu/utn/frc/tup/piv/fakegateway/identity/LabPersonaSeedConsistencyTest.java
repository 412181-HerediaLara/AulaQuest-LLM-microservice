package ar.edu.utn.frc.tup.piv.fakegateway.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Falla si las personas del laboratorio (UUID y rol emitido en X-User-Roles) divergen
 * del seed de platform-fixtures, que es la fuente de verdad de los datos persistidos.
 */
class LabPersonaSeedConsistencyTest {

    private static final Path SEED = Path.of(
            "../platform-fixtures/src/main/resources/db/migration/V2__seed_fixtures.sql");

    /** Rol que emite el gateway (vocabulario de llm-service) -> rol del catálogo de fixtures. */
    private static final Map<String, String> ROLE_EN_SEED = Map.of(
            "ADMIN", "ADMIN_PLATFORM",
            "PROFESSOR", "PROFESSOR",
            "GESTOR", "GESTOR_ACADEMICO",
            "PROFESSOR_READ_ONLY", "PROFESSOR_READ_ONLY");

    private static final Pattern USER_ROW = Pattern.compile("\\('([0-9a-f-]{36})', '([^']+)', '[^']*', TRUE\\)");
    private static final Pattern USER_ROLE_ROW = Pattern.compile("\\('([0-9a-f-]{36})', '([A-Z_]+)'\\)");

    @Test
    void lasPersonasDelLaboratorioCoincidenConElSeedDeFixtures() throws IOException {
        String seed = Files.readString(SEED);
        Map<UUID, String> usuariosSeed = filas(seed, "INSERT INTO fixture_user ", USER_ROW, 2)
                .stream().collect(Collectors.toMap(f -> UUID.fromString(f.get(0)), f -> f.get(1)));
        Map<UUID, String> rolesSeed = filas(seed, "INSERT INTO fixture_user_role ", USER_ROLE_ROW, 2)
                .stream().collect(Collectors.toMap(f -> UUID.fromString(f.get(0)), f -> f.get(1)));

        List<LabPersona> personas = LabPersona.fixtures();
        assertThat(personas).hasSize(usuariosSeed.size());
        for (LabPersona persona : personas) {
            assertThat(usuariosSeed)
                    .as("UUID de %s debe existir en fixture_user", persona.id())
                    .containsKey(persona.userId());
            assertThat(persona.roles()).as("%s debe tener un único rol", persona.id()).hasSize(1);
            String rolSeed = rolesSeed.get(persona.userId());
            assertThat(rolSeed).as("rol de %s en fixture_user_role", persona.id()).isNotNull();
            assertThat(ROLE_EN_SEED).as("rol emitido %s", persona.roles().get(0)).containsKey(persona.roles().get(0));
            assertThat(rolSeed).isEqualTo(ROLE_EN_SEED.get(persona.roles().get(0)));
        }
    }

    private static List<List<String>> filas(String seed, String cabecera, Pattern patron, int grupos) {
        int inicio = seed.indexOf(cabecera);
        assertThat(inicio).as("el seed debe contener %s", cabecera.trim()).isNotNegative();
        int fin = seed.indexOf(';', inicio);
        Matcher matcher = patron.matcher(seed.substring(inicio, fin));
        List<List<String>> resultado = new ArrayList<>();
        while (matcher.find()) {
            List<String> fila = new ArrayList<>();
            for (int g = 1; g <= grupos; g++) {
                fila.add(matcher.group(g));
            }
            resultado.add(fila);
        }
        return resultado;
    }
}
