#!/bin/sh
# Inicializa el MinIO del laboratorio (Taiga #3966). Idempotente: se puede correr en cada `up`.
# Crea el bucket del material del curso (dueño: Tema 02), sube un PDF de ejemplo con su SHA-256 y
# un usuario de SOLO LECTURA para llm-service. Valores de ejemplo, nunca credenciales reales.
set -eu

ALIAS=lab
KEY="templates/${LAB_MATERIAL_TEMPLATE_ID}/materials/${LAB_MATERIAL_ID}/v1/PRD-Plataforma-Gamificada-TP.pdf"

mc alias set "$ALIAS" "http://minio:9000" "$MINIO_ROOT_USER" "$MINIO_ROOT_PASSWORD" >/dev/null

mc mb --ignore-existing "$ALIAS/$MATERIAL_BUCKET"
# Versionado: la referencia puede fijar el versionId exacto que se indexó (adenda #3965, object.versionId).
mc version enable "$ALIAS/$MATERIAL_BUCKET"

SHA256=$(sha256sum /seed/sample.pdf | cut -d' ' -f1)
mc cp --attr "X-Amz-Meta-Content-Sha256=${SHA256}" /seed/sample.pdf "$ALIAS/$MATERIAL_BUCKET/$KEY"

sed "s/BUCKET_PLACEHOLDER/${MATERIAL_BUCKET}/g" /seed/llm-readonly-policy.json > /tmp/llm-readonly-policy.json
mc admin policy create "$ALIAS" llm-material-readonly /tmp/llm-readonly-policy.json
mc admin user add "$ALIAS" "$LLM_MATERIAL_READONLY_ACCESS_KEY" "$LLM_MATERIAL_READONLY_SECRET_KEY"
mc admin policy attach "$ALIAS" llm-material-readonly --user "$LLM_MATERIAL_READONLY_ACCESS_KEY" 2>/dev/null \
  || echo "La política ya estaba asociada al usuario de solo lectura."

echo "MinIO listo: s3://${MATERIAL_BUCKET}/${KEY} (sha256 ${SHA256})"
