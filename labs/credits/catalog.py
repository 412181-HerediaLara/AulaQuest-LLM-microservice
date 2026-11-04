"""Offline validation and explicitly authorized append-only price import.

Operational tooling only; not a Python microservice or a runtime dependency.
The default operation never connects to Docker or writes to a database.
"""
import argparse
import datetime as dt
import decimal
import json
import pathlib
import subprocess
import uuid


def literal(value):
    """Quote SQL data, never executable identifiers."""
    return "'" + str(value).replace("'", "''") + "'"


def validate(rows):
    """Reject incomplete proposals, rounding and duplicate effective prices."""
    if not isinstance(rows, list) or not rows:
        raise ValueError("nonempty catalog array required")
    ids, versions = set(), set()
    result = []
    for item in rows:
        identity = str(uuid.UUID(item['id']))
        provider, model = item['provider'], item['model']
        if provider != 'openai-compatible' or not isinstance(model, str) or not model.strip():
            raise ValueError('explicit provider/model required')
        if len(model) > 128 or any(ord(c) < 32 for c in model):
            raise ValueError('invalid model')
        if not isinstance(item.get('effective_from'), str):
            raise ValueError('approved effective timestamp required')
        instant = dt.datetime.fromisoformat(item['effective_from'].replace('Z', '+00:00'))
        if instant.tzinfo is None:
            raise ValueError('effective_from must include timezone')
        effective = instant.astimezone(dt.timezone.utc).isoformat(timespec='microseconds')
        amounts = []
        for key in ('usd_per_1k_input', 'usd_per_1k_output'):
            value = decimal.Decimal(str(item[key]))
            if not value.is_finite() or value < 0 or value >= 1000000:
                raise ValueError('invalid price')
            if value != value.quantize(decimal.Decimal('0.000001')):
                raise ValueError('price is not exactly representable at scale six')
            amounts.append(format(value, '.6f'))
        version = (provider, model, effective)
        if identity in ids or version in versions:
            raise ValueError('duplicate id or effective model price')
        ids.add(identity)
        versions.add(version)
        result.append((identity, provider, model, *amounts, effective))
    return result


def transaction(rows, approval):
    """Atomic immutable replay; reject conflicting identities and same-time prices."""
    values = ',\n'.join('(' + ','.join(literal(v) for v in row) + ')' for row in rows)
    return f"""BEGIN ISOLATION LEVEL SERIALIZABLE;
SET LOCAL standard_conforming_strings=on;
SET LOCAL lock_timeout='5s';
SET LOCAL statement_timeout='30s';
SELECT pg_advisory_xact_lock(hashtextextended('llm.ai_model_price.import',0));
CREATE TEMP TABLE approved_prices(id uuid,provider text,model text,
  input numeric,output numeric,effective timestamptz) ON COMMIT DROP;
INSERT INTO approved_prices VALUES {values};
DO $import$
BEGIN
  IF EXISTS (SELECT 1 FROM approved_prices a JOIN llm.ai_model_price p
      ON p.id=a.id WHERE (p.provider,p.model,p.usd_per_1k_input,p.usd_per_1k_output,p.effective_from)
      IS DISTINCT FROM (a.provider,a.model,a.input,a.output,a.effective))
    OR EXISTS (SELECT 1 FROM approved_prices a JOIN llm.ai_model_price p
      ON p.provider=a.provider AND p.model=a.model AND p.effective_from=a.effective AND p.id<>a.id)
    OR EXISTS (SELECT 1 FROM approved_prices a JOIN llm.ai_model_price p
      ON p.provider=a.provider AND p.model=a.model AND p.effective_from>a.effective AND p.id<>a.id)
  THEN RAISE EXCEPTION 'catalog conflict or later effective price: no writes committed'; END IF;
END $import$;
INSERT INTO llm.ai_model_price(id,provider,model,usd_per_1k_input,usd_per_1k_output,effective_from)
 SELECT id,provider,model,input,output,effective FROM approved_prices ON CONFLICT(id) DO NOTHING;
SELECT p.id,p.provider,p.model,p.usd_per_1k_input,p.usd_per_1k_output,p.effective_from
 FROM llm.ai_model_price p JOIN approved_prices a ON a.id=p.id ORDER BY p.id;
SELECT {literal(approval)} AS approval_reference;
COMMIT;
"""


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('catalog', type=pathlib.Path)
    action = parser.add_mutually_exclusive_group()
    action.add_argument('--emit-sql', action='store_true')
    action.add_argument('--apply', action='store_true')
    parser.add_argument('--approval-reference')
    parser.add_argument('--expected-image')
    args = parser.parse_args()
    try:
        rows = validate(json.loads(args.catalog.read_text(encoding='utf-8-sig')))
    except (ValueError, TypeError, KeyError, decimal.InvalidOperation):
        parser.error('invalid or incomplete catalog: check UUID, model, exact prices and effective timestamp')
    if not args.apply and not args.emit_sql:
        print(json.dumps({'validated_rows': len(rows), 'writes': False}))
        return
    if not args.approval_reference or not args.approval_reference.strip():
        parser.error('explicit approval-reference required')
    if len(args.approval_reference) > 200 or any(ord(c) < 32 for c in args.approval_reference):
        parser.error('invalid approval reference')
    sql = transaction(rows, args.approval_reference)
    if args.emit_sql and not args.apply:
        print(sql)
        return
    if not args.expected_image:
        parser.error('apply requires expected-image and execution from ~/llm-service')
    project = pathlib.Path.home() / 'llm-service'
    if pathlib.Path.cwd().resolve() != project.resolve():
        parser.error('apply only from ~/llm-service')
    if any(dt.datetime.fromisoformat(r[-1]) > dt.datetime.now(dt.timezone.utc) for r in rows):
        parser.error('apply requires already-effective approved timestamps')
    compose = ['docker', 'compose', '-p', 'llm-service', '-f', 'compose.server.yaml']
    status = subprocess.run(compose + ['ps', '--format', 'json'], check=True,
                            capture_output=True, text=True).stdout
    services = json.loads(status) if status.lstrip().startswith('[') else [json.loads(s) for s in status.splitlines() if s]
    app = [s for s in services if s.get('Service') == 'llm-service']
    if len(app) != 1 or app[0].get('Image') != args.expected_image or app[0].get('State') != 'running':
        parser.error('deployed image/state differs from approved snapshot')
    subprocess.run(compose + ['exec', '-T', 'postgres', 'sh', '-c',
                   'exec psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'],
                   input=sql, text=True, check=True)


if __name__ == '__main__':
    main()
