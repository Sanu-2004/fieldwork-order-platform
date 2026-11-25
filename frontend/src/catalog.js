import { categories, isProductSnapshot } from './model.js';

const sortOptions = new Set(['NAME', 'PRICE_LOW', 'PRICE_HIGH']);

export function catalogFilters(search) {
  const params = new URLSearchParams(search);
  const category = (params.get('category') ?? '').toUpperCase();
  const sort = params.get('sort');
  const pageValue = params.get('page') ?? '';
  const page = /^\d{1,6}$/.test(pageValue) ? Number(pageValue) : 0;
  return {
    q: (params.get('q') ?? '').trim().slice(0, 100),
    category: Object.hasOwn(categories, category) ? category : '',
    sort: sortOptions.has(sort) ? sort : 'NAME',
    page: page <= 100_000 ? page : 0,
    inStock: params.get('inStock') === 'true',
  };
}

export function catalogSearch(filters) {
  const params = new URLSearchParams();
  if (filters.q.trim()) params.set('q', filters.q.trim());
  if (filters.category) params.set('category', filters.category);
  if (filters.sort !== 'NAME') params.set('sort', filters.sort);
  if (filters.page > 0) params.set('page', filters.page);
  if (filters.inStock) params.set('inStock', 'true');
  return params.size ? '?' + params : '';
}

export function productPath(product) {
  return '/products/' + encodeURIComponent(product.sku.toLowerCase());
}

export function readSavedProducts(raw) {
  try {
    const saved = JSON.parse(raw);
    if (!Array.isArray(saved)) return [];
    const unique = new Map();
    for (const product of saved) {
      if (!isProductSnapshot(product)) continue;
      const sku = product.sku.toUpperCase();
      if (!unique.has(sku)) unique.set(sku, product);
      if (unique.size === 30) break;
    }
    return [...unique.values()];
  } catch {
    return [];
  }
}
