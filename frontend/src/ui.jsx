import { useEffect, useRef } from 'react';
import { ChevronLeft, ChevronRight, Package, X } from 'lucide-react';
import { statuses } from './model.js';

const photoSets = {
  '/images/catalog.jpg': ['KEYBOARD', 'MAT', 'MOUSE', 'NOTEBOOK', 'STAND', 'LAMP'],
  '/images/workspace-collection.jpg': ['RISER', 'TRAY', 'CABLE', 'COASTER', 'PEN', 'TASK_LAMP'],
  '/images/focus-collection.jpg': ['HUB', 'SPEAKER', 'HEADPHONES', 'PLANNER', 'TIMER', 'ORGANIZER'],
};
const photos = Object.fromEntries(Object.entries(photoSets).flatMap(([source, keys]) =>
  keys.map((key, index) => [key, {
    '--photo-source': 'url("' + source + '")',
    '--photo-position': (index % 3) * 50 + '% ' + (index < 3 ? '0%' : '100%'),
  }]),
));

export function ProductImage({ product, className = '' }) {
  const key = product.imageKey;
  if (!Object.hasOwn(photos, key)) {
    return <div className={'product-image placeholder ' + className}><Package aria-hidden="true" /></div>;
  }
  return <div className={'product-image photo ' + className} style={photos[key]}
    role="img" aria-label={product.name} />;
}

export function Notice({ error, children, success = false }) {
  if (!error && !children) return null;
  return <p className={'notice' + (success ? ' success' : '')} role={error ? 'alert' : 'status'}>
    {error?.message ?? children}
  </p>;
}

export function PageControls({ page, totalPages, onChange }) {
  if (totalPages <= 1) return null;
  return <nav className="pagination" aria-label="Pagination">
    <button className="icon-button" disabled={page === 0} aria-label="Previous page" onClick={() => onChange(page - 1)}><ChevronLeft /></button>
    <span>Page {page + 1} of {totalPages}</span>
    <button className="icon-button" disabled={page + 1 >= totalPages} aria-label="Next page" onClick={() => onChange(page + 1)}><ChevronRight /></button>
  </nav>;
}

export function Status({ value }) {
  return <span className={'status status-' + value.toLowerCase()}>{statuses[value] ?? value}</span>;
}

export function Dialog({ title, onClose, children, sheet = false }) {
  const ref = useRef(null);
  useEffect(() => {
    const element = ref.current;
    element.showModal();
    return () => element.close();
  }, []);
  return <dialog ref={ref} className={sheet ? 'dialog sheet' : 'dialog'} aria-label={title}
    onCancel={event => { event.preventDefault(); onClose(); }}
    onClick={event => { if (event.target === ref.current) onClose(); }}>
    <div className="dialog-content">
      <div className="dialog-title"><h2>{title}</h2><button type="button" className="icon-button"
        aria-label="Close" onClick={onClose}><X /></button></div>
      {children}
    </div>
  </dialog>;
}
