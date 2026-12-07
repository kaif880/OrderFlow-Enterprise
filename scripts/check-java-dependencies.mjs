import { readFileSync } from 'node:fs';

// These exact package and version matches require features disabled in this deployment.
// Review the applicability and expiry in docs/SECURITY_VERIFICATION.md before renewing any entry.
const residual = new Map([
  ['org.springframework:spring-web@6.2.19|GHSA-549f-4rpc-3rw9', '2027-02-01'],
  ['org.springframework:spring-webmvc@6.2.19|GHSA-j9f9-w8pj-32f8', '2027-02-01'],
  ['org.springframework:spring-webmvc@6.2.19|GHSA-pc63-qcmh-9cmg', '2027-02-01'],
  ['org.springframework:spring-webflux@6.2.19|GHSA-9qf2-26p9-2q2q', '2027-02-01'],
  ['org.springframework:spring-webflux@6.2.19|GHSA-j9f9-w8pj-32f8', '2027-02-01'],
]);

const bom = JSON.parse(readFileSync(process.argv[2], 'utf8'));
const packages = new Map();
for (const component of bom.components ?? []) {
  if (!component.purl?.startsWith('pkg:maven/') || component.group === 'com.orderflow') continue;
  if (!component.group || !component.name || !component.version) throw new Error('Maven component lacks a package coordinate.');
  const name = `${component.group}:${component.name}`;
  packages.set(`${name}@${component.version}`, { package: { ecosystem: 'Maven', name }, version: component.version });
}
if (packages.size === 0) throw new Error('No external Maven packages found in the CycloneDX BOM.');

const today = new Date().toISOString().slice(0, 10);
const entries = [...packages];
let actionable = 0;
let accepted = 0;
for (let index = 0; index < entries.length; index += 100) {
  const batch = entries.slice(index, index + 100);
  const response = await fetch('https://api.osv.dev/v1/querybatch', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ queries: batch.map(([, query]) => query) }),
    signal: AbortSignal.timeout(45000),
  });
  if (!response.ok) throw new Error(`OSV request failed with HTTP ${response.status}.`);
  const { results } = await response.json();
  if (!Array.isArray(results) || results.length !== batch.length || results.some((result) => result.next_page_token)) {
    throw new Error('OSV returned incomplete results.');
  }
  for (const [offset, result] of results.entries()) {
    const [coordinate] = batch[offset];
    for (const { id } of result.vulns ?? []) {
      const expiry = residual.get(`${coordinate}|${id}`);
      if (expiry && today < expiry) {
        console.log(`Documented residual ${coordinate} ${id} through ${expiry}`);
        accepted++;
      } else {
        console.error(`Requires review ${coordinate} ${id}`);
        actionable++;
      }
    }
  }
}
console.log(`OSV scanned ${packages.size} Maven coordinates. ${accepted} documented residual matches. ${actionable} require review.`);
process.exitCode = actionable > 0 ? 1 : 0;
