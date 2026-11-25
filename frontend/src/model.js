export const categories = {
  DESK: 'Desk',
  TECH: 'Tech',
  STATIONERY: 'Stationery',
  LIGHTING: 'Lighting',
  OTHER: 'Other',
};

export const imageNames = {
  NONE: 'No photograph',
  KEYBOARD: 'Keyboard',
  MAT: 'Desk mat',
  MOUSE: 'Mouse',
  NOTEBOOK: 'Notebook',
  STAND: 'Laptop stand',
  LAMP: 'Table lamp',
  RISER: 'Walnut monitor riser',
  TRAY: 'Terrazzo tray',
  CABLE: 'Cable guide',
  COASTER: 'Cork coasters',
  PEN: 'Brass pen',
  TASK_LAMP: 'Adjustable task lamp',
  HUB: 'USB-C hub',
  SPEAKER: 'Desktop speakers',
  HEADPHONES: 'Headphones',
  PLANNER: 'Weekly planner',
  TIMER: 'Desk timer',
  ORGANIZER: 'Desk organizer',
};

export const statuses = {
  PENDING_INVENTORY: 'Reserving stock',
  AWAITING_PAYMENT: 'Awaiting payment',
  CONFIRMED: 'Confirmed',
  CANCELLED: 'Cancelled',
};

const currency = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' });
const dates = new Intl.DateTimeFormat('en-US', { dateStyle: 'medium', timeStyle: 'short' });

export const money = cents => currency.format(cents / 100);
export const date = value => dates.format(new Date(value));
export const reference = id => 'FW-' + id.slice(0, 8).toUpperCase();

export function priceToCents(value) {
  const parts = /^(\d{1,7})(?:\.(\d{1,2}))?$/.exec(value.trim());
  if (!parts) return null;
  const cents = Number(parts[1]) * 100 + Number((parts[2] ?? '').padEnd(2, '0'));
  return cents > 0 && cents <= 100_000_000 ? cents : null;
}

export function emptyCart() {
  return { items: [], key: crypto.randomUUID() };
}

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export function isProductSnapshot(product) {
  return product && typeof product.id === 'string' && typeof product.sku === 'string'
    && /^[A-Z0-9][A-Z0-9_-]{0,59}$/i.test(product.sku)
    && typeof product.name === 'string' && product.name.trim().length > 0
    && Number.isInteger(product.unitPriceCents) && product.unitPriceCents > 0 && product.unitPriceCents <= 100_000_000;
}

export function cartFromStorage(raw) {
  try {
    const data = JSON.parse(raw);
    if (!Array.isArray(data?.items)) return emptyCart();
    const items = [];
    const ids = new Set();
    for (const line of data.items) {
      if (!isProductSnapshot(line?.product) || !uuid.test(line.product.id)
        || !Number.isInteger(line.quantity) || line.quantity < 1 || line.quantity > 1000) continue;
      const id = line.product.id.toLowerCase();
      if (ids.has(id)) continue;
      ids.add(id);
      items.push(line);
      if (items.length === 20) break;
    }
    const key = typeof data.key === 'string' && uuid.test(data.key) && items.length === data.items.length
      ? data.key : crypto.randomUUID();
    return { items, key };
  } catch {
    return emptyCart();
  }
}

export function changeCart(cart, product, quantity) {
  if (!Number.isInteger(quantity) || quantity < 0 || quantity > 1000) return cart;
  const existing = cart.items.find(item => item.product.id === product.id);
  if ((existing?.quantity ?? 0) === quantity || (!existing && cart.items.length >= 20)) return cart;
  const items = existing
    ? cart.items.flatMap(item => item.product.id !== product.id
      ? [item] : quantity ? [{ product, quantity }] : [])
    : [...cart.items, { product, quantity }];
  return { items, key: crypto.randomUUID() };
}

export function cartTotals(cart) {
  return cart.items.reduce((total, { product, quantity }) => ({
    quantity: total.quantity + quantity,
    cents: total.cents + product.unitPriceCents * quantity,
  }), { quantity: 0, cents: 0 });
}
