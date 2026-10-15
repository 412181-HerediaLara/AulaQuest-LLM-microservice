# Copia de la política team-g03 del Vault de la plataforma (tpi-system-compose,
# vault/policies/team.hcl.tpl con __TEAM__=g03). El Vault de desarrollo y el IT usan
# exactamente la misma: si llm-service escribe fuera de secret/tpi/g03/*, falla acá igual
# que en el servidor.
path "secret/data/tpi/g03/*"     { capabilities = ["create", "read", "update", "patch", "delete"] }
path "secret/metadata/tpi/g03/*" { capabilities = ["read", "list", "delete"] }

path "secret/data/tpi/shared/clients/g03" { capabilities = ["read"] }
