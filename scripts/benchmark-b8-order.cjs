/* PostgreSQL efímero, datos sintéticos. Ejecutar desde la raíz con Node y Docker.
 * No conecta a bases existentes; no requiere dependencias npm ni modifica verify.
 * Proyección de las cuatro tablas leídas, con los índices de producción relevantes.
 * Lee queries.sql; JdbcMarketChannelQueryTest comprueba igualdad con el SQL real.
 */
const {execFileSync} = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');
const {loadQueries, bindSynthetic} = require('./b8-benchmark-queries.cjs');
const name = `b8-order-bench-${process.pid}`;
const docker = (...args) => execFileSync('docker', args, {encoding: 'utf8', maxBuffer: 32 * 1024 * 1024});
const sql = text => execFileSync('docker', ['exec', '-i', name, 'psql', '-X', '-qAt', '-v', 'ON_ERROR_STOP=1', '-U', 'postgres'],
  {input: text, encoding: 'utf8', maxBuffer: 32 * 1024 * 1024});
const queries = loadQueries(path.join(__dirname, '../docs/registro/evidencia-b8-rendimiento/queries.sql'));
const local = bindSynthetic(queries['buyer-order']);
// Same result and same per-lot dimensions; global aggregation deliberately
// materializes ALL cohorts before selecting this buyer/order.
const global = bindSynthetic(queries.global);
const ddl = `create schema llm;
 create table llm.credit_market_orders(id uuid primary key,course_cohort_id uuid not null,organization_id uuid not null,
 cap_id uuid not null,caller_service varchar(120) not null,order_reference varchar(200) not null,student_id uuid not null,
 amount_usd numeric(12,4) not null,acquisition varchar(20) not null,state varchar(24) not null,version bigint not null,
 unique(organization_id,caller_service,order_reference));
 create table llm.credit_funding_sources(id uuid primary key,backing varchar(20),approval varchar(20));
 create table llm.credit_lots(id uuid primary key,course_cohort_id uuid not null,student_id uuid,order_id uuid,
 source_id uuid not null,fifo_at timestamptz not null,fifo_sequence bigint generated always as identity);
 create index credit_lots_fifo on llm.credit_lots(course_cohort_id,student_id,fifo_at,fifo_sequence);
 create table llm.credit_postings(id uuid primary key default gen_random_uuid(),lot_id uuid not null,
 dimension varchar(24) not null,delta_usd numeric(24,8) not null);
 create index credit_postings_position on llm.credit_postings(lot_id,dimension);`;
const seed = cohorts => `insert into llm.credit_funding_sources select md5('source:'||n)::uuid,'ACTIVE','APPROVED'
 from generate_series(0,${cohorts - 1}) n on conflict do nothing;
 insert into llm.credit_market_orders select md5('order:'||n)::uuid,md5('cohort:'||((n-1)/1000))::uuid,
 md5('org')::uuid,md5('cap:'||((n-1)/1000))::uuid,'synthetic-market','order:'||n,
 md5('student:'||((n-1)/4))::uuid,0.05,'DIRECT_PURCHASE','DELIVERED',2
 from generate_series(1,${cohorts * 1000}) n on conflict do nothing;
 insert into llm.credit_lots(id,course_cohort_id,student_id,order_id,source_id,fifo_at)
 select md5('lot:'||o.order_reference||':'||n)::uuid,o.course_cohort_id,o.student_id,o.id,
 md5('source:'||((substring(o.order_reference from 7)::int-1)/1000))::uuid,'2026-01-01'::timestamptz
 from llm.credit_market_orders o cross join generate_series(1,5) n on conflict do nothing;
 insert into llm.credit_postings(lot_id,dimension,delta_usd)
 select l.id,d.dimension,d.amount from llm.credit_lots l cross join
 (values ('ALLOCATION',0.01),('CONSUMPTION',0.001),('CONSUMPTION',0.001),('CONSUMPTION',0.001),
 ('RESERVATION',0.001),('RESERVATION',-0.001),('CONSUMPTION_COVERAGE',0),('RESERVATION_COVERAGE',0)) d(dimension,amount)
 where not exists(select 1 from llm.credit_postings p where p.lot_id=l.id);
 analyze llm.credit_market_orders; analyze llm.credit_funding_sources; analyze llm.credit_lots; analyze llm.credit_postings;`;
const output = process.argv[2] || 'target/b8-order-benchmark';
fs.mkdirSync(output, {recursive: true});
let created = false;
(async () => {
  try {
    docker('run', '--rm', '-d', '--name', name, '-e', 'POSTGRES_PASSWORD=synthetic-only', 'pgvector/pgvector:pg16');
    created = true;
    let ready = false;
    for (let i = 0; i < 60 && !ready; i++) {
      try { docker('exec', name, 'pg_isready', '-U', 'postgres'); ready = true; }
      catch { await new Promise(resolve => setTimeout(resolve, 1000)); }
    }
    if (!ready) throw new Error('PostgreSQL no disponible');
    sql(ddl);
    const results = [];
    for (const cohorts of [10, 40]) {
      sql(seed(cohorts));
      const resultLocal = sql(local), resultGlobal = sql(global);
      if (resultLocal !== resultGlobal) throw new Error('Resultados distintos entre consultas');
      const row = {cohorts, students: cohorts * 250, orders: cohorts * 1000, lots: cohorts * 5000, postings: cohorts * 40000};
      for (const [label, queryText] of [['buyer-order', local], ['global', global]]) {
        const samples = [];
        for (let attempt = 0; attempt < 3; attempt++) {
          const plan = JSON.parse(sql(`explain (analyze,buffers,format json) ${queryText}`));
          fs.writeFileSync(path.join(output, `${cohorts}-${label}-${attempt}.json`), JSON.stringify(plan, null, 2));
          const top = plan[0];
          samples.push({ms: top['Execution Time'], hit: top.Plan['Shared Hit Blocks'], read: top.Plan['Shared Read Blocks']});
        }
        row[label] = samples;
      }
      results.push(row);
      console.log(JSON.stringify(row));
    }
    fs.writeFileSync(path.join(output, 'summary.json'), JSON.stringify({postgres: sql('select version()'), results}, null, 2));
    fs.writeFileSync(path.join(output, 'executed-queries.sql'), `${local};\n${global};\n`);
  } finally { if (created) docker('rm', '-f', name); }
})().catch(error => { console.error(error.message); process.exitCode = 1; });
