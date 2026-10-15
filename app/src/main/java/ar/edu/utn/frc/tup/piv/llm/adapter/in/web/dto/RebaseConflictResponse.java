package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto;

import java.util.UUID;

public record RebaseConflictResponse(UUID id, String key, String classification, String resolution) { }
