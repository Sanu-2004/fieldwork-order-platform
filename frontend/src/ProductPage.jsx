import { useEffect, useState } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';
import { Check, ChevronRight, Heart, Package, ShoppingBag } from 'lucide-react';
import { pathWithQuery } from './api.js';
import { categories, money } from './model.js';
import { ProductCard } from './Shop.jsx';
import { Notice, ProductImage } from './ui.jsx';
import { useRemote } from './useRemote.js';

export default function ProductPage({ onAdd, saved, onSave }) {
  const { sku } = useParams();
  const { state } = useLocation();
  const from = typeof state?.from === 'string' && /^(?:\/|\/shop|\/saved)(?:\?[^#]*)?$/.test(state.from)
    ? state.from : '/shop';
  const valid = /^[A-Z0-9][A-Z0-9_-]{0,59}$/i.test(sku ?? '');
  const product = useRemote(valid ? '/api/products/by-sku/' + encodeURIComponent(sku) : null);

  if (!valid || product.error?.status === 404) {
    return <section className="container page-space empty">
      <Package /><h1>Product unavailable</h1><p>This product may have moved or been removed from the catalog.</p>
      <Link className="button primary" to={from}>Back to catalog</Link>
    </section>;
  }
  if (product.error) {
    return <section className="container page-space">
      <Notice error={product.error} /><button className="button secondary" onClick={product.reload}>Try again</button>
    </section>;
  }
  if (!product.data) return <div className="container page-space" role="status">Loading product…</div>;
  return <ProductDetail key={product.data.id} product={product.data} from={from} onAdd={onAdd} onSave={onSave}
    saved={saved.some(item => item.id === product.data.id)} />;
}

function ProductDetail({ product, from, onAdd, onSave, saved }) {
  const [quantity, setQuantity] = useState(1);
  const stock = useRemote('/api/products/' + product.id + '/stock', undefined, 15000);
  const related = useRemote(pathWithQuery('/api/products', { category: product.category, size: 5, inStock: true }));
  const available = stock.data?.available;
  const maximum = Math.min(available ?? 1, 1000);
  const selected = Math.min(quantity, Math.max(maximum, 1));
  const recommendations = (related.data?.content ?? []).filter(item => item.id !== product.id).slice(0, 3);
  const categoryLink = pathWithQuery('/shop', { category: product.category });

  useEffect(() => {
    document.title = product.name + ' — Fieldwork';
    return () => { document.title = 'Fieldwork — Desk essentials'; };
  }, [product.name]);

  return <article className="container product-page">
    <nav className="breadcrumbs" aria-label="Breadcrumb">
      <Link to={from}>Catalog</Link><ChevronRight size={15} /><Link to={categoryLink}>{categories[product.category] ?? 'Other'}</Link>
      <ChevronRight size={15} /><span aria-current="page">{product.name}</span>
    </nav>
    <div className="product-layout">
      <div className="detail-photo"><ProductImage product={product} /></div>
      <div className="detail-intro">
        <p className="eyebrow">{categories[product.category] ?? 'Other'}</p>
        <h1>{product.name}</h1>
        <p className="detail-price">{money(product.unitPriceCents)}</p>
        <p className="detail-description">{product.description}</p>
      </div>
      <div className="purchase-box">
        <div className="total-row">
          <span className={'status ' + (available === 0 ? 'status-cancelled' : available > 0 ? 'status-confirmed' : '')}
            aria-live="polite">
            {available === undefined ? stock.error ? 'Stock unavailable' : 'Checking stock…'
              : available === 0 ? 'Out of stock' : available <= 5 ? 'Only ' + available + ' left' : 'In stock'}
          </span>
          <span className="muted">SKU {product.sku}</span>
        </div>
        <div className="purchase-actions">
          <label className="quantity-label">Quantity
            <input type="number" min="1" step="1" max={Math.max(maximum, 1)} value={selected} disabled={!available}
              onChange={event => setQuantity(Math.min(Math.max(Math.trunc(Number(event.target.value)) || 1, 1), maximum))} />
          </label>
          <button className="button primary" disabled={!available} onClick={() => onAdd(product, selected, maximum)}>
            <ShoppingBag size={18} /> Add to bag
          </button>
          <button className={'icon-button save-button' + (saved ? ' is-saved' : '')}
            aria-label={saved ? 'Remove saved product' : 'Save product'} aria-pressed={saved} onClick={() => onSave(product)}>
            <Heart size={21} />
          </button>
        </div>
        <Notice error={stock.error} />
        <details className="purchase-disclosure">
          <summary>How checkout works</summary>
          <p>Checkout verifies current pricing and availability. Stock is reserved after an order is placed, and payment is simulated.</p>
        </details>
      </div>
    </div>
    <div className="product-notes">
      {product.highlights?.length > 0 && <section className="surface">
        <h2>Highlights</h2>
        <ul className="highlights">{product.highlights.map((item, index) => <li key={index}><Check size={18} />{item}</li>)}</ul>
      </section>}
      <section className="surface">
        <h2>Product specifications</h2>
        {product.specifications?.length ? <dl className="specifications">
          {product.specifications.map(({ label, value }) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}
        </dl> : <p className="muted">Additional specifications are unavailable.</p>}
      </section>
    </div>
    {recommendations.length > 0 && <section className="related-products">
      <div className="section-heading"><h2>You may also like</h2><Link className="back-link" to={categoryLink}>Shop {categories[product.category] ?? 'more'}</Link></div>
      <div className="product-grid">
        {recommendations.map(item => <ProductCard key={item.id} product={item} onAdd={onAdd} from={from} />)}
      </div>
    </section>}
  </article>;
}
