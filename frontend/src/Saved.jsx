import { Link } from 'react-router-dom';
import { Heart } from 'lucide-react';
import { pathWithQuery } from './api.js';
import { ProductCard } from './Shop.jsx';
import { Notice } from './ui.jsx';
import { useRemote } from './useRemote.js';

export default function Saved({ products, onRemove }) {
  const batch = products.length > 0 ? pathWithQuery('/api/products/by-skus', {
    sku: products.map(product => product.sku).join(','),
  }) : null;
  const live = useRemote(batch);
  const active = new Map((live.data ?? []).map(product => [product.id, product]));

  return <section className="container page-space saved-page">
    <div className="section-heading">
      <div><h1>Saved products</h1><p>Keep a shortlist of pieces for your workspace.</p></div>
      {products.length > 0 && <Link className="back-link" to="/shop">Back to catalog</Link>}
    </div>
    {products.length === 0 ? <div className="surface empty">
      <Heart /><h2>No saved products yet</h2><p>Save a product from its page to find it here later.</p>
      <Link className="button primary" to="/shop">Browse catalog</Link>
    </div> : <>
      <Notice error={live.error} />
      {live.error && <button className="button secondary" onClick={live.reload}>Refresh saved products</button>}
      <div className="product-grid">
        {products.map(product => <ProductCard key={product.id} product={active.get(product.id) ?? product}
          onRemove={onRemove} from="/saved" unavailable={Boolean(live.data && !active.has(product.id))} />)}
      </div>
    </>}
  </section>;
}
