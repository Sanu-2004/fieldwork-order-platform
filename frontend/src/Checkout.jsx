import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { ShoppingBag, ShieldCheck } from 'lucide-react';
import { api } from './api.js';
import { money } from './model.js';
import { Notice, ProductImage } from './ui.jsx';

export default function Checkout({ cart, token, onQuantity, onOrder }) {
  const [revision, setRevision] = useState(0);
  const [result, setResult] = useState(null);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState(null);
  const quote = result?.key === cart.key && result.revision === revision ? result.data : null;
  const quoteError = result?.key === cart.key && result.revision === revision ? result.error : null;
  const items = new Map((quote?.items ?? []).map(item => [item.productId, item]));

  useEffect(() => {
    if (!cart.items.length) return;
    const abort = new AbortController();
    const options = { token, signal: abort.signal };
    async function review() {
      try {
        const existing = await api('/api/orders/by-key/' + cart.key, options).catch(failure => {
          if (failure.status !== 404) throw failure;
          return null;
        });
        if (abort.signal.aborted) return;
        if (existing) {
          onOrder(existing, cart.key);
          return;
        }
        const data = await api('/api/orders/quote', {
          ...options, method: 'POST',
          body: { items: cart.items.map(({ product, quantity }) => ({ productId: product.id, quantity })) },
        });
        if (!abort.signal.aborted) setResult({ key: cart.key, revision, data });
      } catch (failure) {
        if (!abort.signal.aborted) setResult({ key: cart.key, revision, error: failure });
      }
    }
    review();
    return () => abort.abort();
  }, [cart, token, revision, onOrder]);

  async function placeOrder() {
    if (!quote?.canCheckout || submitting) return;
    setSubmitting(true);
    setError(null);
    try {
      const order = await api('/api/orders', {
        method: 'POST', token, key: cart.key,
        body: { items: quote.items.map(item => ({ productId: item.productId, quantity: item.quantity,
          expectedUnitPriceCents: item.unitPriceCents })) },
      });
      onOrder(order, cart.key);
    } catch (failure) {
      setError(failure);
      if ([409, 422].includes(failure.status)) setRevision(value => value + 1);
    } finally {
      setSubmitting(false);
    }
  }

  function changeQuantity(product, quantity) {
    setError(null);
    onQuantity(product, quantity);
  }

  return <section className="container page-space checkout-page">
    <div className="section-heading"><div><h1>Checkout</h1>
      <p>Review current prices and availability before placing your order.</p></div>
      <Link className="back-link" to="/shop">Back to catalog</Link></div>
    {!cart.items.length ? <div className="surface empty"><ShoppingBag /><h2>Your bag is empty</h2>
      <Link className="button primary" to="/shop">Browse catalog</Link></div> : <div className="checkout-layout">
      <section className="surface">
        <h2>Items in your bag</h2>
        <ul className="checkout-items">{cart.items.map(({ product, quantity }) => {
          const item = items.get(product.id);
          const price = item?.unitPriceCents;
          const revised = price != null && price !== product.unitPriceCents;
          return <li key={product.id}>
            <ProductImage className="thumb" product={product} />
            <div className="checkout-item-info">
              <strong>{item?.name ?? product.name}</strong>
              <p className="muted">{quantity} × {price != null ? money(price) : money(product.unitPriceCents)}</p>
              {revised && <p className="checkout-update">Price updated from {money(product.unitPriceCents)}.</p>}
              {item?.status === 'UNAVAILABLE' && <p className="checkout-warning">This product is no longer available.</p>}
              {item?.status === 'INSUFFICIENT_STOCK' && <p className="checkout-warning">{item.available
                ? 'Only ' + item.available + ' available.' : 'This product is out of stock.'}</p>}
              <div className="checkout-item-actions">
                {item?.status === 'INSUFFICIENT_STOCK' && item.available > 0 && <button className="text-button"
                  disabled={submitting} onClick={() => changeQuantity(product, item.available)}>Use available quantity</button>}
                <button className="text-button" disabled={submitting} aria-label={'Remove ' + product.name}
                  onClick={() => changeQuantity(product, 0)}>Remove</button>
              </div>
            </div>
            {price != null && <strong>{money(price * quantity)}</strong>}
          </li>;
        })}</ul>
      </section>
      <section className="surface checkout-summary">
        <h2>Order summary</h2>
        <Notice error={error ?? quoteError} />
        {!quote && !quoteError && <p className="muted" role="status">Checking prices and stock…</p>}
        {quote && <div className="total-row"><span>{quote.canCheckout ? 'Subtotal' : 'Subtotal of priced items'}</span>
          <strong>{money(quote.totalCents)}</strong></div>}
        {quote && !quote.canCheckout && <p className="checkout-warning">Update your bag to continue.</p>}
        <button className="button primary wide" disabled={!quote?.canCheckout || submitting} onClick={placeOrder}>
          {submitting ? 'Placing order…' : 'Place order'}
        </button>
        {quoteError && <button className="button secondary" onClick={() => setRevision(value => value + 1)}>Try again</button>}
        <p className="checkout-note"><ShieldCheck size={18} /> Stock is reserved after you place the order. Payment is simulated.</p>
      </section>
    </div>}
  </section>;
}
