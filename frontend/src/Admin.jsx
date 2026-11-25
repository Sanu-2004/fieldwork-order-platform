import { useDeferredValue, useState } from 'react';
import { ChevronDown, Layers3, PackagePlus, Pencil, Plus, RotateCw, Search } from 'lucide-react';
import { api, pathWithQuery } from './api.js';
import { categories, imageNames, money, priceToCents } from './model.js';
import { Dialog, Notice, PageControls, ProductImage } from './ui.jsx';
import { useRemote } from './useRemote.js';

export default function Admin({ token }) {
  const [search, setSearch] = useState('');
  const [status, setStatus] = useState('ALL');
  const [page, setPage] = useState(0);
  const [editor, setEditor] = useState(null);
  const [message, setMessage] = useState('');
  const q = useDeferredValue(search.trim());
  const inventory = useRemote(pathWithQuery('/api/admin/products', { q, status, page, size: 12 }), token);
  const latestRow = editor?.row &&
    (inventory.data?.content.find(item => item.product.id === editor.row.product.id) ?? editor.row);

  function saved(text) {
    setEditor(null);
    setMessage(text);
    inventory.reload();
  }

  return <section className="container page-space admin">
    <div className="admin-heading">
      <div className="admin-identity"><span className="record-icon"><Layers3 size={24} /></span><div>
        <p className="eyebrow">Admin workspace</p><h1>Inventory</h1>
        <p>Manage products, prices, visibility, and available stock.</p>
      </div></div>
      <button className="button primary" onClick={() => { setMessage(''); setEditor({ kind: 'new' }); }}><Plus size={19} /> Add product</button>
    </div>
    <Notice success>{message}</Notice>
    <Notice error={inventory.error} />
    <div className="inventory-surface">
      <div className="inventory-tools">
        <div><h2>Products</h2><span className="muted">{inventory.data && inventory.data.totalElements + ' results'}</span></div>
        <div className="inventory-filters">
          <label className="search control"><Search size={17} /><span className="sr-only">Search inventory</span>
            <input type="search" placeholder="Search name or SKU" maxLength={100} value={search}
              onChange={event => { setSearch(event.target.value); setPage(0); }} /></label>
          <label className="select control"><span className="sr-only">Filter by status</span>
            <select value={status} onChange={event => { setStatus(event.target.value); setPage(0); }}>
              <option value="ALL">All statuses</option><option value="ACTIVE">Active</option><option value="INACTIVE">Inactive</option>
            </select><ChevronDown size={16} /></label>
          <button className="icon-button" aria-label="Refresh inventory" onClick={inventory.reload}><RotateCw size={17} /></button>
        </div>
      </div>
      {inventory.loading && <p className="table-feedback" role="status">Loading inventory…</p>}
      {inventory.data && (inventory.data.content.length ? <>
        <div className="table-wrap"><table className="inventory-table">
          <thead><tr><th scope="col">Product</th><th scope="col">Category</th><th scope="col">Price</th>
            <th scope="col">Available</th><th scope="col">Status</th><th scope="col">Actions</th></tr></thead>
          <tbody>{inventory.data.content.map(row => {
            const { product, available } = row;
            return <tr key={product.id}>
              <td><div className="table-product"><ProductImage product={product} className="thumb" />
                <div><strong>{product.name}</strong><span>{product.sku}</span></div></div></td>
              <td>{categories[product.category] ?? 'Other'}</td><td className="tabular">{money(product.unitPriceCents)}</td>
              <td className={'tabular' + (available <= 5 ? ' low-stock' : '')}>{available}</td>
              <td><span className={'status ' + (product.active ? 'status-confirmed' : 'status-cancelled')}>{product.active ? 'Active' : 'Inactive'}</span></td>
              <td><div className="table-actions">
                <button className="icon-button" title="Edit product" aria-label={'Edit ' + product.name}
                  onClick={() => { setMessage(''); setEditor({ kind: 'edit', row }); }}><Pencil size={17} /></button>
                <button className="icon-button" title="Adjust stock" aria-label={'Adjust stock for ' + product.name}
                  onClick={() => { setMessage(''); setEditor({ kind: 'stock', row }); }}><PackagePlus size={18} /></button>
              </div></td>
            </tr>;
          })}</tbody>
        </table></div>
        <PageControls page={page} totalPages={inventory.data.totalPages} onChange={setPage} />
      </> : <div className="empty"><h3>No matching products</h3><p>Change your search or status filter.</p></div>)}
    </div>
    {editor && (editor.kind === 'stock'
      ? <StockEditor row={latestRow} token={token} onClose={() => setEditor(null)} onSaved={saved} refresh={inventory.reload} />
      : <ProductEditor product={editor.row?.product} token={token} onClose={() => setEditor(null)} onSaved={saved} />)}
  </section>;
}

function ProductEditor({ product, token, onClose, onSaved }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  async function submit(event) {
    event.preventDefault();
    const form = Object.fromEntries(new FormData(event.currentTarget));
    const unitPriceCents = priceToCents(form.price);
    if (unitPriceCents === null) {
      setError(new Error('Enter a price from $0.01 to $1,000,000 with up to two decimal places.'));
      return;
    }
    const lines = value => value.split(/\r?\n/).map(line => line.trim()).filter(Boolean);
    const highlights = lines(form.highlights);
    const specifications = lines(form.specifications).map(line => {
      const separator = line.indexOf(':');
      return separator < 0 ? { label: '', value: '' } : {
        label: line.slice(0, separator).trim(), value: line.slice(separator + 1).trim(),
      };
    });
    if (highlights.length > 8 || highlights.some(value => value.length > 120)) {
      setError(new Error('Use up to eight highlights with 120 characters each.'));
      return;
    }
    if (specifications.length > 12 || specifications.some(({ label, value }) =>
      !label || !value || label.length > 48 || value.length > 120)) {
      setError(new Error('Enter up to 12 specifications with a label and value on each line.'));
      return;
    }
    const details = { name: form.name, description: form.description, unitPriceCents,
      category: form.category, imageKey: form.imageKey, highlights, specifications };
    setError(null);
    setBusy(true);
    try {
      await api(product ? '/api/products/' + product.id : '/api/products', {
        token, method: product ? 'PUT' : 'POST',
        body: product ? { ...details, active: form.active === 'on' }
          : { ...details, sku: form.sku.trim().toUpperCase(), initialStock: Number(form.initialStock) },
      });
      onSaved(product ? 'Product updated.' : 'Product added to the catalog.');
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(false);
    }
  }

  return <Dialog title={product ? 'Edit product' : 'Add product'} onClose={busy ? () => {} : onClose} sheet>
    <form className="form-stack" onSubmit={submit}>
      <label>Product name<input name="name" maxLength={160} defaultValue={product?.name} required /></label>
      <label>SKU<input name="sku" maxLength={60} defaultValue={product?.sku} disabled={Boolean(product)}
        pattern="[A-Za-z0-9][A-Za-z0-9_\-]{0,59}" required /></label>
      <label>Description<textarea name="description" rows={4} maxLength={1000} defaultValue={product?.description} /></label>
      <div className="form-columns">
        <label>Price in USD<input name="price" inputMode="decimal" defaultValue={product ? (product.unitPriceCents / 100).toFixed(2) : ''}
          placeholder="29.00" required /></label>
        {!product && <label>Initial stock<input name="initialStock" type="number" min="0" max="1000000" defaultValue="0" required /></label>}
      </div>
      <div className="form-columns">
        <label>Category<span className="select control"><select name="category" defaultValue={product?.category ?? 'OTHER'}>
          {Object.entries(categories).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
        </select><ChevronDown size={16} /></span></label>
        <label>Photograph<span className="select control"><select name="imageKey" defaultValue={product?.imageKey ?? 'NONE'}>
          {Object.entries(imageNames).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
        </select><ChevronDown size={16} /></span></label>
      </div>
      <label>Highlights<textarea name="highlights" rows={3} maxLength={1000}
        defaultValue={(product?.highlights ?? []).join('\n')} placeholder="One highlight per line" /></label>
      <label>Product specifications<textarea name="specifications" rows={4} maxLength={2050}
        defaultValue={(product?.specifications ?? []).map(({ label, value }) => label + ': ' + value).join('\n')}
        placeholder={'Material: Walnut\nDimensions: 30 × 15 cm'} /></label>
      {product && <label className="checkbox"><input type="checkbox" name="active" defaultChecked={product.active} /> Visible in the shop</label>}
      <Notice error={error} />
      <button className="button primary" disabled={busy}>{busy ? 'Saving…' : product ? 'Save changes' : 'Add product'}</button>
    </form>
  </Dialog>;
}

function StockEditor({ row, token, onClose, onSaved, refresh }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);
  const [delta, setDelta] = useState('');

  async function submit(event) {
    event.preventDefault();
    const quantity = Number(delta);
    if (!Number.isInteger(quantity) || quantity === 0) {
      setError(new Error('Enter a positive or negative whole number.'));
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const result = await api('/api/products/' + row.product.id + '/stock', {
        token, method: 'PATCH', body: { delta: quantity, expectedAvailable: row.available },
      });
      onSaved(row.product.name + ' now has ' + result.available + ' available.');
    } catch (failure) {
      setError(failure);
      if (failure.status === 409) refresh();
    } finally {
      setBusy(false);
    }
  }

  return <Dialog title="Adjust stock" onClose={busy ? () => {} : onClose}>
    <form className="form-stack" onSubmit={submit}>
      <div className="table-product"><ProductImage product={row.product} className="thumb" />
        <div><strong>{row.product.name}</strong><p className="muted">Currently available {row.available}</p></div></div>
      <label>Stock change<input type="number" min="-1000000" max="1000000" value={delta}
        onChange={event => setDelta(event.target.value)} placeholder="e.g. 10 or -5" required /></label>
      <small className="muted">Use a positive number to add or a negative number to remove available units.</small>
      <Notice error={error} />
      <button className="button primary" disabled={busy}>{busy ? 'Updating…' : 'Update stock'}</button>
    </form>
  </Dialog>;
}
