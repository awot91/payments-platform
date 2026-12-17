// Random transfers between 100 accounts, then a check that the books still balance.
// Run it with: docker compose run --rm load
import http from 'k6/http';
import { check } from 'k6';

const base = __ENV.BASE_URL || 'http://localhost:8080/v1';
const run = Date.now();

export const options = {
  vus: Number(__ENV.VUS || 50),
  duration: __ENV.DURATION || '30s',
  thresholds: { checks: ['rate==1'] },
};

function post(path, body, key) {
  return http.post(base + path, JSON.stringify(body), {
    headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key },
  });
}

export function setup() {
  const accounts = [];
  for (let i = 0; i < 100; i++) {
    const id = post('/accounts', { name: `Load ${i}`, currency: 'USD' }, `${run}-open-${i}`).json('id');
    post('/deposits', { accountId: id, amount: 1_000_000_00, currency: 'USD' }, `${run}-fund-${i}`);
    accounts.push(id);
  }
  return accounts;
}

export default function (accounts) {
  const from = Math.floor(Math.random() * accounts.length);
  const to = (from + 1 + Math.floor(Math.random() * (accounts.length - 1))) % accounts.length;
  const reply = post(
    '/transfers',
    { fromAccountId: accounts[from], toAccountId: accounts[to], amount: 1, currency: 'USD' },
    `${run}-${__VU}-${__ITER}`,
  );
  check(reply, { 'transfer accepted': (r) => r.status === 201 });
}

export function teardown() {
  check(http.get(`${base}/trial-balance`), { 'books balance': (r) => r.json('healthy') === true });
}
