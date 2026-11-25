import test from 'node:test';
import assert from 'node:assert/strict';
import { cartTotals, changeCart, emptyCart, priceToCents } from '../src/model.js';
import { pathWithQuery } from '../src/api.js';

test('catalog queries encode reserved characters and preserve page zero', () => {
  assert.equal(pathWithQuery('/api/products', { q: 'a & b', page: 0, category: '' }),
    '/api/products?q=a+%26+b&page=0');
});

test('prices convert to exact integer cents within API bounds', () => {
  assert.equal(priceToCents('0.29'), 29);
  assert.equal(priceToCents(' 105.4 '), 10540);
  assert.equal(priceToCents('1000000'), 100000000);
  for (const invalid of ['', '0', '1.001', '-10.00', '1e3', '1000000.01']) {
    assert.equal(priceToCents(invalid), null);
  }
});

test('cart changes rotate the checkout key while a retry preserves it', () => {
  const item = { id: 'product-one', unitPriceCents: 1200 };
  const initial = emptyCart();
  const cart = changeCart(initial, item, 2);
  assert.notEqual(cart.key, initial.key);
  assert.equal(changeCart(cart, item, 2), cart);
  assert.equal(changeCart(cart, item, 1001), cart);
  assert.deepEqual(cartTotals(cart), { quantity: 2, cents: 2400 });
  const removed = changeCart(cart, item, 0);
  assert.notEqual(removed.key, cart.key);
  assert.equal(removed.items.length, 0);
});
