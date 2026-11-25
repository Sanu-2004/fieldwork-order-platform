import { test, expect } from '@playwright/test';
import { randomUUID } from 'node:crypto';

const adminEmail = process.env.ADMIN_EMAIL ?? 'admin@example.test';
const adminPassword = process.env.ADMIN_PASSWORD;

async function adminToken(request) {
  if (!adminPassword) throw new Error('Generate the local administrator password via the setup script.');
  const response = await request.post('/api/auth/login', { data: { email: adminEmail, password: adminPassword } });
  expect(response.status()).toBe(200);
  return (await response.json()).accessToken;
}

async function archive(request, token, product) {
  const response = await request.put('/api/products/' + product.id, {
    headers: { Authorization: 'Bearer ' + token },
    data: { name: product.name, description: product.description, unitPriceCents: product.unitPriceCents, active: false },
  });
  expect(response.status()).toBe(200);
}

const checkoutTest = test.extend({
  fixture: async ({ request }, use) => {
    const token = await adminToken(request);
    const response = await request.post('/api/products', {
      headers: { Authorization: 'Bearer ' + token },
      data: { sku: 'BROWSER-' + randomUUID().slice(0, 8).toUpperCase(), name: 'Browser Test Mouse',
        description: 'Temporary checkout fixture', unitPriceCents: 2200, initialStock: 4,
        category: 'TECH', imageKey: 'MOUSE' },
    });
    expect(response.status()).toBe(201);
    const product = await response.json();
    try {
      await use(product);
    } finally {
      await archive(request, token, product);
    }
  },
});

async function signIn(page, email, password) {
  await page.getByRole('button', { name: 'Sign in', exact: true }).first().click();
  const dialog = page.getByRole('dialog');
  await dialog.getByLabel('Email').fill(email);
  await dialog.getByLabel('Password').fill(password);
  await dialog.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(dialog).toHaveCount(0);
}

checkoutTest('customer rechecks a price and recovers an order after a lost response', async ({ page, fixture, request }) => {
  await page.goto('/');
  await expect(page.getByRole('heading', { name: /make room for good work/i })).toBeVisible();
  await page.getByRole('button', { name: 'Tech', exact: true }).click();
  await expect(page.getByRole('link', { name: 'View Arc Wireless Mouse' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'View Dune Felt Desk Mat' })).toHaveCount(0);
  await page.getByRole('searchbox', { name: 'Search products' }).fill(fixture.sku);
  await page.getByRole('button', { name: 'Add ' + fixture.name + ' to bag' }).click();
  await page.getByRole('dialog').getByRole('button', { name: 'Sign in to order' }).click();

  const dialog = page.getByRole('dialog');
  await dialog.getByRole('button', { name: 'Create an account' }).click();
  await dialog.getByLabel('Name').fill('Browser Customer');
  await dialog.getByLabel('Email').fill('browser-' + randomUUID() + '@example.test');
  await dialog.getByLabel('Password').fill(randomUUID());
  await dialog.getByRole('button', { name: 'Create account', exact: true }).click();

  await page.getByRole('dialog', { name: 'Your bag' }).getByRole('button', { name: 'Review checkout' }).click();
  await expect(page).toHaveURL(/\/checkout$/);
  await expect(page.getByText('Checkout', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Place order' })).toBeEnabled();
  const change = await request.put('/api/products/' + fixture.id, {
    headers: { Authorization: 'Bearer ' + await adminToken(request) },
    data: { name: fixture.name, description: fixture.description, unitPriceCents: 2300, active: true },
  });
  expect(change.status()).toBe(200);
  await page.getByRole('button', { name: 'Place order' }).click();
  await expect(page.getByText('A product price changed. Review the updated checkout quote.')).toBeVisible();
  await expect(page.getByText('$23.00', { exact: true }).first()).toBeVisible();

  await page.route('**/api/orders', async route => {
    if (route.request().method() !== 'POST') {
      await route.continue();
      return;
    }
    const accepted = await route.fetch();
    expect(accepted.status()).toBe(202);
    await route.abort('failed');
  });
  await page.getByRole('button', { name: 'Place order' }).click();
  await expect(page.getByText('The store is temporarily unavailable. Try again shortly.')).toBeVisible();
  await page.reload();
  await expect(page).toHaveURL(/\/orders\/[0-9a-f-]+$/);
  await page.getByRole('button', { name: 'Approve payment' }).click();
  await expect(page.getByText('Your order is confirmed.', { exact: false })).toBeVisible();
  await page.getByRole('link', { name: 'Inbox', exact: true }).click();
  await expect(page.getByText('Your order is confirmed.', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Mark as read' }).click();
  await expect(page.getByRole('button', { name: 'Mark as read' })).toHaveCount(0);
  await page.goto('/admin');
  await expect(page.getByRole('heading', { name: 'Administrator access required' })).toBeVisible();
});

test('administrator creates products and changes pricing, stock, and visibility', async ({ page, request }) => {
  if (!adminPassword) throw new Error('Generate the local administrator password via the setup script.');
  const sku = 'WEB-' + randomUUID().slice(0, 8).toUpperCase();
  const name = 'Browser Test Lamp';
  let created;
  try {
    await page.goto('/admin');
    await signIn(page, adminEmail, adminPassword);
    await expect(page.getByRole('heading', { name: 'Inventory', exact: true })).toBeVisible();
    await page.getByRole('button', { name: 'Add product', exact: true }).click();

    const form = page.getByRole('dialog');
    await form.getByLabel('Product name').fill(name);
    await form.getByLabel('SKU', { exact: true }).fill(sku);
    await form.getByLabel('Description').fill('Temporary browser fixture');
    await form.getByLabel('Price in USD').fill('40.00');
    await form.getByLabel('Initial stock').fill('9');
    await form.getByLabel('Category').selectOption('LIGHTING');
    await form.getByLabel('Photograph').selectOption('LAMP');
    await form.getByLabel('Highlights').fill('Adjustable brightness');
    await form.getByLabel('Product specifications').fill('Finish: Ivory');
    const creation = page.waitForResponse(response => response.request().method() === 'POST'
      && new URL(response.url()).pathname === '/api/products' && response.status() === 201);
    await form.getByRole('button', { name: 'Add product', exact: true }).click();
    created = await (await creation).json();

    await page.getByRole('searchbox', { name: 'Search inventory' }).fill(sku);
    const row = page.getByRole('row').filter({ hasText: sku });
    await expect(row.getByRole('cell', { name: '9', exact: true })).toBeVisible();
    await row.getByRole('button', { name: 'Adjust stock for ' + name }).click();
    await form.getByLabel('Stock change').fill('2');
    await form.getByRole('button', { name: 'Update stock' }).click();
    await expect(row.getByRole('cell', { name: '11', exact: true })).toBeVisible();

    await row.getByRole('button', { name: 'Edit ' + name }).click();
    await form.getByLabel('Price in USD').fill('38.50');
    await form.getByRole('button', { name: 'Save changes' }).click();
    await expect(row.getByRole('cell', { name: '$38.50', exact: true })).toBeVisible();

    await page.getByRole('link', { name: 'Shop', exact: true }).click();
    await page.getByRole('searchbox', { name: 'Search products' }).fill(sku);
    await expect(page.getByRole('link', { name: 'View ' + name })).toBeVisible();
    await expect(page.getByText('$38.50', { exact: true })).toBeVisible();

    await page.getByRole('link', { name: 'Admin', exact: true }).click();
    await page.getByRole('searchbox', { name: 'Search inventory' }).fill(sku);
    await row.getByRole('button', { name: 'Edit ' + name }).click();
    await form.getByLabel('Visible in the shop').uncheck();
    await form.getByRole('button', { name: 'Save changes' }).click();
    await expect(row.getByText('Inactive', { exact: true })).toBeVisible();

    await page.getByRole('link', { name: 'Shop', exact: true }).click();
    await page.getByRole('searchbox', { name: 'Search products' }).fill(sku);
    await expect(page.getByRole('heading', { name: 'No products found' })).toBeVisible();
  } finally {
    if (created) {
      await archive(request, await adminToken(request), { ...created, unitPriceCents: 3850 });
    }
  }
});

test('mobile catalog loads the hero and fits the viewport', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/');
  const hero = page.getByRole('img', { name: 'A walnut desk with a cream keyboard, notebook, and green desk mat' });
  await expect(hero).toBeVisible();
  await expect.poll(() => hero.evaluate(image => image.naturalWidth)).toBeGreaterThan(1000);
  await page.getByRole('link', { name: 'Browse collection' }).click();
  await expect(page.getByRole('heading', { name: 'Shop the collection' })).toBeVisible();
  expect(await page.locator('body').evaluate(body => body.scrollWidth)).toBeLessThanOrEqual(390);
  await page.goto('/products/fw-riser');
  const title = page.getByRole('heading', { name: 'Canopy Monitor Riser', exact: true });
  const photo = page.getByRole('img', { name: 'Canopy Monitor Riser', exact: true });
  await expect(title).toBeVisible();
  expect((await title.boundingBox()).y).toBeLessThan((await photo.boundingBox()).y);
  expect(await page.locator('body').evaluate(body => body.scrollWidth)).toBeLessThanOrEqual(390);
});
