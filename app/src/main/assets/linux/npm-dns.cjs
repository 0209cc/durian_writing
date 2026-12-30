'use strict';
// Preloaded in npm only. Keep the original HTTPS host, SNI and certificate verification.
const dns = require('node:dns');
const { isIP } = require('node:net');
const hosts = new Map(Object.entries(JSON.parse(process.env.WRITING_NPM_DNS)));
delete process.env.WRITING_NPM_DNS;
const lookup = dns.lookup;
const asyncLookup = dns.promises.lookup;

function records(host, options) {
  const values = hosts.get(host);
  if (!values) return null;
  const family = typeof options === 'number' ? options : options?.family;
  const selected = values.map(address => ({address, family: isIP(address)}))
    .filter(row => row.family && (!family || family === row.family || family === `IPv${row.family}`));
  if (!selected.length) throw Object.assign(new Error('No matching Android address'), {code: 'ENOTFOUND'});
  return options?.all ? selected : selected[0];
}

dns.lookup = function(host, options, cb) {
  if (!hosts.has(host)) return lookup.apply(this, arguments);
  if (typeof options === 'function') { cb = options; options = {}; }
  let result;
  try { result = records(host, options); }
  catch (err) { return process.nextTick(cb, err); }
  if (options?.all) process.nextTick(cb, null, result);
  else process.nextTick(cb, null, result.address, result.family);
};
dns.promises.lookup = async (host, options) => records(host, options) ?? asyncLookup(host, options);
require('node:module').syncBuiltinESMExports();
