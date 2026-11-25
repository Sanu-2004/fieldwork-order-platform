import test from 'node:test';
import assert from 'node:assert/strict';
import { catalogFilters, catalogSearch, productPath, readSavedProducts } from '../src/catalog.js';
import { cartFromStorage } from '../src/model.js';

test('catalog URLs round-trip filters and normalize malformed shared links', () => {
  const filters = catalogFilters('?q=++Walnut+%26+brass+&category=TECH&sort=PRICE_HIGH&page=3&inStock=true');
  assert.deepEqual(filters, { q: 'Walnut & brass', category: 'TECH', sort: 'PRICE_HIGH', page: 3, inStock: true });
  assert.equal(catalogSearch(filters), '?q=Walnut+%26+brass&category=TECH&sort=PRICE_HIGH&page=3&inStock=true');
  assert.deepEqual(catalogFilters('?category=BAD&sort=BOGUS&page=-7&inStock=maybe'),
    { q: '', category: '', sort: 'NAME', page: 0, inStock: false });
  assert.equal(catalogFilters('?page=99999999999').page, 0);
  assert.equal(catalogFilters('?q=' + 'a'.repeat(120)).q.length, 100);
});

test('product links use the immutable SKU and saved products recover safely', () => {
  assert.equal(productPath({ sku: 'FW_DESK-MAT' }), '/products/fw_desk-mat');
  const saved = readSavedProducts(JSON.stringify([
    { sku: 'FW-MOUSE', id: 'id-one', name: 'Mouse', unitPriceCents: 4900 },
    { sku: 'FW-MOUSE', id: 'id-one', name: 'Duplicate', unitPriceCents: 4900 },
    { sku: '<invalid>', name: 'Bad', unitPriceCents: -10 },
  ]));
  assert.deepEqual(saved.map(product => product.name), ['Mouse']);
  assert.deepEqual(readSavedProducts('broken json'), []);
});

test('restored carts reject corrupt quantities and avoid duplicating a product line', () => {
  const product = { id: 'e910e812-4e95-4daf-8ca9-9ad827da8321', sku: 'FW-MOUSE', name: 'Mouse', unitPriceCents: 4900 };
  const key = '752079a3-5316-4bf8-bbc8-233c35b10504';
  const saved = cartFromStorage(JSON.stringify({ key, items: [{ product, quantity: 2 }] }));
  assert.equal(saved.key, key);
  const repaired = cartFromStorage(JSON.stringify({ key, items: [
    { product, quantity: 2 }, { product, quantity: 1 }, { product: { id: 'bad' }, quantity: -5 },
  ] }));
  assert.equal(repaired.items.length, 1);
  assert.notEqual(repaired.key, key);
  assert.equal(cartFromStorage('not-json').items.length, 0);
});
