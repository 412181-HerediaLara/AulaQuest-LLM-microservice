const fs = require('node:fs');

const names = ['buyer-order', 'global'];
const parameters = ["md5('org')::uuid", "'synthetic-market'", "'order:1'"];

function parseQueries(source) {
  const sections = source.trim().split(/^-- name: /m);
  if (sections.shift().trim()) throw new Error('SQL must start with a named query');
  const queries = {};
  for (const section of sections) {
    const [header, ...lines] = section.split(/\r?\n/);
    const name = header.trim();
    const text = lines.join('\n').trim();
    if (!names.includes(name) || queries[name]) throw new Error(`Unknown or duplicate query: ${name}`);
    if (!text.endsWith(';') || text.slice(0, -1).includes(';')) throw new Error(`Expected one statement: ${name}`);
    const query = text.slice(0, -1).trim();
    if ((query.match(/\?/g) || []).length !== parameters.length) throw new Error(`Expected three parameters: ${name}`);
    queries[name] = query;
  }
  if (Object.keys(queries).length !== names.length) throw new Error('Both benchmark queries are required');
  return queries;
}

function bindSynthetic(query) {
  let index = 0;
  if ((query.match(/\?/g) || []).length !== parameters.length) throw new Error('Expected three parameters');
  return query.replace(/\?/g, () => parameters[index++]);
}

const loadQueries = file => parseQueries(fs.readFileSync(file, 'utf8'));
module.exports = {parseQueries, bindSynthetic, loadQueries};
