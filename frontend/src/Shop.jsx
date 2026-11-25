import { useDeferredValue } from 'react';
import { Link, useLocation, useSearchParams } from 'react-router-dom';
import { ChevronDown, Plus, Search } from 'lucide-react';
import { pathWithQuery } from './api.js';
import { catalogFilters, catalogSearch, productPath } from './catalog.js';
import { categories, money } from './model.js';
import { Notice, PageControls, ProductImage } from './ui.jsx';
import { useRemote } from './useRemote.js';

export default function Shop({ onAdd, home = false }) {
  const [params, setParams] = useSearchParams();
  const filters = catalogFilters(params);
  const deferredQuery = useDeferredValue(filters.q);
  const location = useLocation();
  const { data, error, loading, reload } = useRemote(pathWithQuery('/api/products', {
    q: deferredQuery, category: filters.category, sort: filters.sort, page: filters.page, size: 12,
    inStock: filters.inStock ? true : undefined,
  }));

  function update(patch, typing = false) {
    const next = new URLSearchParams(catalogSearch({ ...filters, page: 0, ...patch }));
    if (typing && patch.q) next.set('q', patch.q);
    setParams(next, { replace: typing });
  }

  return <div className={'container shop' + (home ? '' : ' catalog-page')}>
    {home && <section className="hero" aria-labelledby="hero-title">
      <div className="hero-copy">
        <p className="eyebrow">The workspace collection</p>
        <h1 id="hero-title">Make room for<br className="hero-break" /> good work.</h1>
        <p>Considered essentials for the space you work in, from quiet keyboards to warm lighting.</p>
        <Link className="button primary" to="/shop">Browse collection</Link>
      </div>
      <img className="hero-image" src="/images/workspace.jpg" alt="A walnut desk with a cream keyboard, notebook, and green desk mat" fetchPriority="high" />
    </section>}

    <section id="collection" className="catalog" aria-labelledby="catalog-title">
      <div className="section-heading">
        <div>
          {home ? <h2 id="catalog-title">Shop the collection</h2> : <h1 id="catalog-title">Shop the collection</h1>}
          {data && <p aria-live="polite">{data.totalElements} {data.totalElements === 1 ? 'product' : 'products'}</p>}
        </div>
        <label className="select control">
          <span className="sr-only">Sort products</span>
          <select value={filters.sort} onChange={event => update({ sort: event.target.value })}>
            <option value="NAME">Sort by name</option>
            <option value="PRICE_LOW">Price, low to high</option>
            <option value="PRICE_HIGH">Price, high to low</option>
          </select><ChevronDown size={16} />
        </label>
      </div>
      <div className="catalog-tools">
        <div className="category-tabs" aria-label="Product categories">
          {[['', 'All essentials'], ...Object.entries(categories)].map(([key, name]) => <button key={key}
            className={filters.category === key ? 'selected' : ''} aria-pressed={filters.category === key}
            onClick={() => update({ category: key })}>{name}</button>)}
        </div>
        <div className="catalog-availability">
          <label className="checkbox stock-filter"><input type="checkbox" checked={filters.inStock}
            onChange={event => update({ inStock: event.target.checked })} /> In stock only</label>
          <label className="search control"><Search size={17} /><span className="sr-only">Search products</span>
            <input type="search" placeholder="Search name or SKU" maxLength={100} value={(params.get('q') ?? '').slice(0, 100)}
              onChange={event => update({ q: event.target.value }, true)} /></label>
        </div>
      </div>
      <Notice error={error} />
      {error && <button className="button secondary" onClick={reload}>Try again</button>}
      {loading && <div className="product-grid" role="status" aria-label="Loading products">
        {[0, 1, 2].map(item => <div key={item} className="product-skeleton" />)}
      </div>}
      {data && (data.content.length ? <>
        <div className="product-grid">
          {data.content.map(product => <ProductCard key={product.id} product={product} onAdd={onAdd}
            from={location.pathname + location.search} />)}
        </div>
        <PageControls page={filters.page} totalPages={data.totalPages} onChange={page => {
          update({ page });
          document.getElementById('collection')?.scrollIntoView({ block: 'start' });
        }} />
      </> : <div className="empty catalog-empty">
        <h3>{data.totalElements ? 'No products on this page' : 'No products found'}</h3>
        <p>{data.totalElements ? 'Go back to the first page.' : 'Try another search, category, or stock filter.'}</p>
        <button className="button secondary" onClick={() => data.totalElements
          ? update({ page: 0 }) : update({ q: '', category: '', inStock: false })}>
          {data.totalElements ? 'First page' : 'Clear filters'}</button>
      </div>)}
    </section>
  </div>;
}

export function ProductCard({ product, onAdd, from, onRemove, unavailable = false }) {
  const path = productPath(product);
  return <article className="product-card">
    <Link className="product-picture" to={path} state={{ from }} aria-label={'View ' + product.name}>
      <ProductImage product={product} />
    </Link>
    <div className="product-info">
      <div>
        <p>{categories[product.category] ?? 'Other'}</p>
        <h3><Link className="text-button" to={path} state={{ from }}>{product.name}</Link></h3>
        {unavailable ? <p className="product-stock sold-out">No longer available</p> : <>
          <strong>{money(product.unitPriceCents)}</strong>
          {product.inStock === false && <p className="product-stock sold-out">Out of stock</p>}
        </>}
      </div>
      {onRemove ? <button className="text-button remove-saved"
        aria-label={'Remove ' + product.name + ' from saved items'} onClick={() => onRemove(product)}>Remove</button> :
        <button className="add-button" disabled={product.inStock === false}
          aria-label={'Add ' + product.name + ' to bag'} onClick={() => onAdd(product)}><Plus size={21} /></button>}
    </div>
  </article>;
}
