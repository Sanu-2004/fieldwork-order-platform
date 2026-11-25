import { test, expect } from '@playwright/test';

test('product deep links show details, specifications and related items after refresh', async ({ page }) => {
  await page.goto('/products/fw-mouse');
  await expect(page.getByRole('heading', { name: 'Arc Wireless Mouse', exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Product specifications' })).toBeVisible();
  await expect(page.getByText('2.4 GHz wireless', { exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'You may also like' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('heading', { name: 'Arc Wireless Mouse', exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'View Halftone Mechanical Keyboard' }).first().click();
  await expect(page).toHaveURL(/\/products\/fw-keyboard$/);
  await expect(page.getByRole('heading', { name: 'Halftone Mechanical Keyboard', exact: true })).toBeVisible();
});

test('catalog filters survive refresh and saved items survive navigation', async ({ page }) => {
  await page.goto('/shop?category=DESK&sort=PRICE_LOW&inStock=true');
  await expect(page.getByRole('heading', { name: 'Shop the collection' })).toBeVisible();
  await expect(page.getByLabel('Sort products')).toHaveValue('PRICE_LOW');
  await expect(page.getByLabel('In stock only')).toBeChecked();
  await expect(page.getByRole('link', { name: 'View Arc Wireless Mouse' })).toHaveCount(0);
  await page.reload();
  await expect(page.getByLabel('Sort products')).toHaveValue('PRICE_LOW');
  await page.goto('/products/fw-mouse');
  await page.getByRole('button', { name: 'Save product' }).click();
  await page.getByRole('link', { name: 'Saved' }).click();
  await expect(page.getByRole('link', { name: 'View Arc Wireless Mouse' })).toBeVisible();
  await page.reload();
  await expect(page.getByRole('link', { name: 'View Arc Wireless Mouse' })).toBeVisible();
  await page.getByRole('button', { name: 'Remove Arc Wireless Mouse from saved items' }).click();
  await expect(page.getByRole('heading', { name: 'No saved products yet' })).toBeVisible();
});

test('unknown product and an invalid catalog filter have recovery paths', async ({ page }) => {
  await page.goto('/products/does-not-exist');
  await expect(page.getByRole('heading', { name: 'Product unavailable' })).toBeVisible();
  await page.getByRole('link', { name: 'Back to catalog' }).click();
  await expect(page).toHaveURL(/\/shop$/);
  await page.goto('/shop?category=unknown&sort=bad&page=999999');
  await expect(page.getByRole('link', { name: 'View Arc Wireless Mouse' })).toBeVisible();
});

test('out-of-stock items can be saved and cannot be added from their detail page', async ({ page }) => {
  await page.goto('/products/fw-task-lamp');
  await expect(page.getByText('Out of stock', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Add to bag', exact: true })).toBeDisabled();
  await page.getByRole('button', { name: 'Save product' }).click();
  await expect(page.getByRole('button', { name: 'Remove saved product' })).toBeVisible();
});
