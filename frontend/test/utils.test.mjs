import test from 'node:test';
import assert from 'node:assert/strict';
import { isJwtValidForRole, parseJwtClaims } from '../dist-test/lib/jwt.js';
import { formatCurrency, formatQuantity, shortId } from '../dist-test/lib/format.js';

function makeFakeJwt(payload) {
  const header = Buffer.from(JSON.stringify({ alg: 'HS384', typ: 'JWT' })).toString('base64url');
  const body = Buffer.from(JSON.stringify(payload)).toString('base64url');
  return `${header}.${body}.sig`;
}

test('JWT role & expiry UI hints validate DEVELOPER vs CUSTOMER safely', () => {
  const futureExp = Math.floor(Date.now() / 1000) + 3600;
  const pastExp = Math.floor(Date.now() / 1000) - 60;

  const devToken = makeFakeJwt({ sub: 'd1', principalType: 'DEVELOPER', exp: futureExp });
  const custToken = makeFakeJwt({ sub: 'c1', principalType: 'CUSTOMER', appId: 'a1', exp: futureExp });
  const expiredDev = makeFakeJwt({ sub: 'd1', principalType: 'DEVELOPER', exp: pastExp });

  assert.equal(isJwtValidForRole(devToken, 'DEVELOPER'), true);
  assert.equal(isJwtValidForRole(devToken, 'CUSTOMER'), false);
  assert.equal(isJwtValidForRole(custToken, 'CUSTOMER'), true);
  assert.equal(isJwtValidForRole(custToken, 'DEVELOPER'), false);
  assert.equal(isJwtValidForRole(expiredDev, 'DEVELOPER'), false);
  assert.equal(isJwtValidForRole('malformed.token', 'DEVELOPER'), false);
  assert.equal(parseJwtClaims(custToken)?.appId, 'a1');
});

test('Currency and quantity formatters handle INR and edge values', () => {
  assert.match(formatCurrency(1234.5, 'INR'), /1,234\.50/);
  assert.equal(formatQuantity(2.5), '2.5');
  assert.equal(formatQuantity(null), '0');
  assert.equal(shortId('abcdef1234567890'), 'abcdef12...');
});
