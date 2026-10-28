package ar.edu.utn.frc.tup.piv.fakegateway.identity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Persona fixture del laboratorio, elegible desde POST /lab/login.
 *
 * @param id identificador estable usado en el login
 * @param userId UUID que viaja como claim sub y en X-User-Id
 * @param displayName nombre visible en la consola del laboratorio
 * @param roles roles que viajan en el token
 */
public record LabPersona(String id, UUID userId, String displayName, List<String> roles) {

    /** Id del usuario admin sembrado por platform-fixtures; es un usuario, no una organización. */
    private static final UUID ADMIN_USER_ID = new UUID(0x4000L, 0x8000000000000001L);

    /** Personas fixture del laboratorio; orden estable para la consola. */
    private static final List<LabPersona> FIXTURES = List.of(
            new LabPersona("admin-plataforma", ADMIN_USER_ID,
                    "Admin de plataforma", List.of("ADMIN")),
            new LabPersona("profesor", UUID.fromString("00000000-0000-4000-8000-000000000002"),
                    "Profesor", List.of("PROFESSOR")),
            new LabPersona("gestor-academico", UUID.fromString("00000000-0000-4000-8000-000000000003"),
                    "Gestor académico", List.of("GESTOR")),
            new LabPersona("profesor-solo-lectura", UUID.fromString("00000000-0000-4000-8000-000000000004"),
                    "Profesor solo lectura", List.of("PROFESSOR_READ_ONLY")));

    /**
     * Personas fixture disponibles.
     *
     * @return lista inmutable
     */
    public static List<LabPersona> fixtures() {
        return FIXTURES;
    }

    /**
     * Busca una persona fixture por id.
     *
     * @param id identificador de la persona
     * @return la persona si existe
     */
    public static Optional<LabPersona> findById(String id) {
        return FIXTURES.stream().filter(persona -> persona.id().equals(id)).findFirst();
    }
}
