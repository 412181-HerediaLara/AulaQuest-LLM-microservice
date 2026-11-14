package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.UUID;

public record HelpImageContent(UUID imageId, String contentType, String sha256, byte[] bytes) { }
