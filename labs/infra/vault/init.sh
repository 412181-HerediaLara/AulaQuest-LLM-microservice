#!/bin/sh
# Vault de desarrollo (ADR-027): deja el AppRole g03 con la política team-g03 de la
# plataforma y escribe role_id y secret_id en /vault/auth para que llm-service se
# autentique igual que en el servidor. Solo para desarrollo: el Vault corre en modo dev.
set -eu
export VAULT_ADDR=http://vault:8200 VAULT_TOKEN=dev-root
until vault status >/dev/null 2>&1; do sleep 1; done
vault auth list | grep -q '^approle/' || vault auth enable approle >/dev/null
vault policy write team-g03 /init/team-g03.hcl >/dev/null
vault write auth/approle/role/g03 token_policies=team-g03 token_ttl=1h token_max_ttl=4h secret_id_ttl=0 >/dev/null
vault read -field=role_id auth/approle/role/g03/role-id > /vault/auth/role_id
vault write -f -field=secret_id auth/approle/role/g03/secret-id > /vault/auth/secret_id
echo "AppRole g03 listo en /vault/auth"
