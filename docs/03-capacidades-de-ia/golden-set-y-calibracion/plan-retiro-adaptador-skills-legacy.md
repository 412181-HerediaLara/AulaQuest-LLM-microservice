# Plan de retiro del adaptador legacy de skills

El modelo versionado (`evaluator_skill_artifacts` y `evaluator_skill_versions`) es la fuente de
verdad para contenido, favoritos, etiquetas, clones, asociaciones de catálogo y snapshots de
calibración. Las rutas `/evaluator-skills/...` se mantienen como adaptadores compatibles: sus
operaciones de favorito y clonado escriben en las tablas versionadas y sus respuestas conservan
el formato histórico. Las tablas legacy de favoritos y tags quedan como datos de migración y no
deben recibir escrituras nuevas.

## Etapas

1. **Consolidar datos:** Flyway copia los tags legacy a `evaluator_skill_catalog_tags` y los
   asocia a la última versión de cada familia. La migración vigente de favoritos ya conserva los
   favoritos históricos en `evaluator_skill_version_favorites`. Los clones creados por la ruta
   legacy deben crear artefacto, versión, linaje, tags y asociaciones versionadas en la misma
   transacción.
2. **Mantener compatibilidad:** conservar las rutas y serialización legacy mientras los clientes
   existentes las consuman; toda lectura y escritura nueva opera sobre el modelo versionado.
   No se vuelven a poblar `evaluator_skill_favorites` ni `evaluator_skill_tags`.
3. **Migrar clientes:** mover las integraciones al catálogo y las rutas de versiones explícitas,
   incluyendo selección por `skill_version_id`, tags versionados y favoritos fijados a versión.
   Antes de retirar el adaptador, medir su uso en telemetría sin registrar contenido de skills ni
   identificadores sensibles.
4. **Retirar en una versión posterior:** cuando los consumidores estén migrados y el período de
   compatibilidad acordado haya terminado, proponer una migración compatible que elimine las
   rutas y tablas legacy. Ese plazo y la eliminación física requieren aprobación de los dueños del
   contrato y de datos; este plan no los presume.

El adaptador no crea una segunda fuente de verdad: transforma claves legacy a versiones exactas y
delegará las escrituras en el almacenamiento versionado hasta que los clientes dejen de llamarlo.
