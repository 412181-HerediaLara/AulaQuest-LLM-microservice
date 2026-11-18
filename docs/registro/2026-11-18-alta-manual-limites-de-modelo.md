# Alta manual auditada de los límites de un modelo

Fecha: 2026-11-18. Cambio aditivo sin migración (`llm-service.openapi.yaml` 4.106.0).

- **Brecha.** Los modelos de proveedores que no publican la ventana de contexto (OpenCode Go, OpenAI oficial, Anthropic, gateways compatibles) quedaban sin certificar y "Calibrar" respondía `409 PROVIDER_LIMITS_UNAVAILABLE` sin salida desde la interfaz. La doc 15 preveía un alta manual auditada de límites.
- **Decisión.** `PUT` y `DELETE /admin/provider-credentials/{credentialId}/deployments/{deploymentId}/capability-limits` (ADMIN, alcance de organización). Escriben en el JSONB `capabilities` el mismo snapshot y firma que el worker de refresco, con `source: MANUAL`, `declared_by_user_id` y `reason`, y registran auditoría. Un dato certificado por el proveedor no se pisa (`409 PROVIDER_LIMITS_PUBLISHED`). El worker no borra el snapshot manual y lo reemplaza por el del proveedor (`source: PROVIDER`, con log y auditoría) cuando este publica la ventana.
- **Qué ve el panel.** `limits_certified` y `limits_source` opcionales en los modelos de las tarjetas de proveedor y en `Deployment`.
- **Documentos.** `docs/03-capacidades-de-ia/golden-set-y-calibracion/15-certificacion-de-capacidades-de-deployment.md`, OpenAPI 4.106.0.
- **Pruebas.** `DeploymentCapabilityLimitsServiceTest`, `DeploymentCapabilityServiceTest`, `DeploymentCapabilityRefreshWorkerTest`, `DeploymentResponseTest`, `ProviderCredentialAdminControllerTest`, `DeploymentCapabilityManualLimitsIT`, `AllEndpointsRequireIdentityIT` y `OpenApiContractTest`.
