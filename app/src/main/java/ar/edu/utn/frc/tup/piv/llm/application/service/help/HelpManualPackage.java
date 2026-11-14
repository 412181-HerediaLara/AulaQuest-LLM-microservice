package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.util.Map;

public record HelpManualPackage(String markdown, Map<String, byte[]> images) { }
