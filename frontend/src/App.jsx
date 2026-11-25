import { useCallback, useEffect, useState } from 'react';
import { Link, NavLink, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import { Leaf, Minus, Plus, ShoppingBag, UserRound } from 'lucide-react';
import { api, sessionExpiredEvent } from './api.js';
import { readSavedProducts } from './catalog.js';
import { cartFromStorage, cartTotals, changeCart, emptyCart, money } from './model.js';
import { Dialog, Notice, ProductImage } from './ui.jsx';
import Shop from './Shop.jsx';
import { Inbox, Orders, OrderRoute } from './Orders.jsx';
import Admin from './Admin.jsx';
import ProductPage from './ProductPage.jsx';
import Saved from './Saved.jsx';
import Checkout from './Checkout.jsx';

const tokenKey = 'fieldwork.token';
const cartKey = 'fieldwork.cart';
const savedKey = 'fieldwork.saved';

function readStorage(key) {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function persist(key, value) {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch {
    // Shopping still works when browser storage is disabled.
  }
}

function Brand() {
  return <Link className="brand" to="/" aria-label="Fieldwork home">
    <span className="brand-icon"><Leaf size={19} strokeWidth={2.1} /></span>
    <span>fieldwork<span className="brand-dot">.</span></span>
  </Link>;
}

export default function App() {
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const [token, setToken] = useState(() => sessionStorage.getItem(tokenKey));
  const [user, setUser] = useState(null);
  const [checking, setChecking] = useState(Boolean(token));
  const [sessionError, setSessionError] = useState(null);
  const [cart, setCart] = useState(() => cartFromStorage(readStorage(cartKey)));
  const [saved, setSaved] = useState(() => readSavedProducts(readStorage(savedKey)));
  const [panel, setPanel] = useState(null);
  const [returnToCart, setReturnToCart] = useState(false);
  const [bagMessage, setBagMessage] = useState('');
  const [toast, setToast] = useState('');
  const totals = cartTotals(cart);

  useEffect(() => persist(cartKey, cart), [cart]);
  useEffect(() => persist(savedKey, saved), [saved]);
  useEffect(() => { window.scrollTo(0, 0); }, [pathname]);
  useEffect(() => {
    if (!toast) return;
    const timer = setTimeout(() => setToast(''), 4000);
    return () => clearTimeout(timer);
  }, [toast]);
  useEffect(() => {
    function expireSession(event) {
      if (sessionStorage.getItem(tokenKey) !== event.detail) return;
      sessionStorage.removeItem(tokenKey);
      setToken(null);
      setUser(null);
      setChecking(false);
      setSessionError(null);
      setToast('Your session expired. Sign in to continue.');
    }
    window.addEventListener(sessionExpiredEvent, expireSession);
    return () => window.removeEventListener(sessionExpiredEvent, expireSession);
  }, []);
  useEffect(() => {
    if (!token) return;
    const request = new AbortController();
    api('/api/users/me', { token, signal: request.signal }).then(profile => {
      setUser(profile);
      setSessionError(null);
    }).catch(error => {
      if (request.signal.aborted) return;
      if (error.status === 401) {
        sessionStorage.removeItem(tokenKey);
        setToken(null);
        setUser(null);
      } else {
        setSessionError(error);
      }
    }).finally(() => { if (!request.signal.aborted) setChecking(false); });
    return () => request.abort();
  }, [token]);

  function signedIn(accessToken, profile) {
    sessionStorage.setItem(tokenKey, accessToken);
    setToken(accessToken);
    setUser(profile);
    setSessionError(null);
    setPanel(returnToCart ? 'cart' : null);
    setReturnToCart(false);
  }

  function signOut() {
    sessionStorage.removeItem(tokenKey);
    setToken(null);
    setUser(null);
    setChecking(false);
    setSessionError(null);
    navigate('/');
  }

  function add(product, count = 1, maximum = 1000) {
    const previous = cart.items.find(item => item.product.id === product.id)?.quantity ?? 0;
    if (!previous && cart.items.length >= 20) {
      setBagMessage('Your bag can hold up to 20 different products.');
    } else if (previous + count > maximum) {
      setBagMessage('Your bag would exceed the available quantity for ' + product.name + '.');
    } else {
      setCart(current => changeCart(current, product, previous + count));
      setBagMessage('');
    }
    setPanel('cart');
  }

  function toggleSaved(product) {
    const alreadySaved = saved.some(item => item.id === product.id);
    if (alreadySaved) {
      setSaved(current => current.filter(item => item.id !== product.id));
    } else if (saved.length < 30) {
      setSaved(current => [...current, product]);
    } else {
      setToast('Your saved list can hold up to 30 products.');
    }
  }

  function changeQuantity(product, quantity) {
    setBagMessage('');
    setCart(current => changeCart(current, product, quantity));
  }

  const placedOrder = useCallback((order, submittedKey) => {
    setCart(current => current.key === submittedKey ? emptyCart() : current);
    navigate('/orders/' + order.id, { replace: true });
  }, [navigate]);

  function guard(screen, admin = false, prompt) {
    if (checking) return <div className="container page-space" role="status">Checking your session…</div>;
    if (sessionError) return <div className="container page-space"><Notice error={sessionError} />
      <button className="button secondary" onClick={signOut}>Reset session</button></div>;
    if (!user) return <div className="container page-space empty">
      <h1>Sign in to continue</h1>
      <p>{prompt ?? (admin ? 'Inventory management requires an administrator account.' : 'Sign in to see your orders and messages.')}</p>
      <button className="button primary" onClick={() => setPanel('auth')}>Sign in</button>
    </div>;
    if (admin && user.role !== 'ADMIN') return <div className="container page-space empty">
      <h1>Administrator access required</h1><Link className="button secondary" to="/">Back to shop</Link>
    </div>;
    return screen;
  }

  return <>
    <a className="skip-link" href="#content">Skip to content</a>
    <header className="site-header">
      <div className="container topbar">
        <Brand />
        <nav className="top-nav" aria-label="Main navigation">
          <NavLink to="/shop">Shop</NavLink><NavLink to="/saved">Saved</NavLink>
          <NavLink to="/orders">Orders</NavLink><NavLink to="/inbox">Inbox</NavLink>
          {user?.role === 'ADMIN' && <NavLink to="/admin">Admin</NavLink>}
        </nav>
        <div className="top-actions">
          <button className="account-button" onClick={() => { setReturnToCart(false); setPanel('auth'); }}>
            <UserRound size={19} /> <span>{user?.name?.split(' ')[0] ?? 'Sign in'}</span>
          </button>
          <button className="cart-button" aria-label={'Open bag, ' + totals.quantity + ' items'} onClick={() => {
            setBagMessage(''); setPanel('cart');
          }}>
            <ShoppingBag size={18} /><span>{totals.quantity}</span>
          </button>
        </div>
      </div>
    </header>
    <main id="content">
      <Routes>
        <Route path="/" element={<Shop onAdd={add} home />} />
        <Route path="/shop" element={<Shop onAdd={add} />} />
        <Route path="/products/:sku" element={<ProductPage onAdd={add} saved={saved} onSave={toggleSaved} />} />
        <Route path="/saved" element={<Saved products={saved} onRemove={toggleSaved} />} />
        <Route path="/checkout" element={guard(<Checkout cart={cart} token={token} onQuantity={changeQuantity}
          onOrder={placedOrder} />, false, 'Sign in to review prices and place your order.')} />
        <Route path="/orders" element={guard(<Orders key={user?.id} token={token} />)} />
        <Route path="/orders/:id" element={guard(<OrderRoute key={user?.id} token={token} />)} />
        <Route path="/inbox" element={guard(<Inbox key={user?.id} token={token} />)} />
        <Route path="/admin" element={guard(<Admin key={user?.id} token={token} />, true)} />
        <Route path="*" element={<div className="container page-space empty"><h1>Page not found</h1><Link className="button secondary" to="/shop">Back to shop</Link></div>} />
      </Routes>
    </main>
    <footer className="site-footer">
      <div className="container footer-inner"><Brand />
        <Link to="/admin">Admin workspace</Link></div>
    </footer>
    {panel === 'auth' && <Account user={user} onClose={() => { setPanel(null); setReturnToCart(false); }}
      onSignIn={signedIn} onSignOut={() => { signOut(); setPanel(null); }} />}
    {panel === 'cart' && <Cart cart={cart} user={user} message={bagMessage} onClose={() => setPanel(null)}
      onQuantity={changeQuantity}
      onSignIn={() => {
        setReturnToCart(true); setPanel('auth');
      }} onCheckout={() => {
        setPanel(null); navigate('/checkout');
      }} />}
    {toast && <div className="store-toast" role="status">{toast}</div>}
  </>;
}

function Account({ user, onClose, onSignIn, onSignOut }) {
  const [registering, setRegistering] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  async function submit(event) {
    event.preventDefault();
    const { email, password, name } = Object.fromEntries(new FormData(event.currentTarget));
    setBusy(true);
    setError(null);
    try {
      if (registering) await api('/api/auth/register', { method: 'POST', body: { name, email, password } });
      const { accessToken } = await api('/api/auth/login', { method: 'POST', body: { email, password } });
      const profile = await api('/api/users/me', { token: accessToken });
      onSignIn(accessToken, profile);
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(false);
    }
  }

  return <Dialog title={user ? 'Your account' : registering ? 'Create an account' : 'Sign in'} onClose={busy ? () => {} : onClose}>
    {user ? <div className="form-stack"><div><strong>{user.name}</strong><p className="muted">{user.email}</p></div>
      <button className="button secondary" onClick={onSignOut}>Sign out</button></div> :
      <form className="form-stack" onSubmit={submit}>
        {registering && <label>Name<input name="name" autoComplete="name" maxLength={100} required /></label>}
        <label>Email<input name="email" type="email" autoComplete="email" required /></label>
        <label>Password<input name="password" type="password" autoComplete={registering ? 'new-password' : 'current-password'}
          minLength={registering ? 12 : 1} maxLength={72} required /></label>
        {registering && <small className="muted">Use at least 12 characters.</small>}
        <Notice error={error} />
        <button className="button primary" disabled={busy}>{busy ? 'Please wait…' : registering ? 'Create account' : 'Sign in'}</button>
        <button type="button" className="text-button" disabled={busy} onClick={() => { setRegistering(!registering); setError(null); }}>
          {registering ? 'I already have an account' : 'Create an account'}
        </button>
      </form>}
  </Dialog>;
}

function Cart({ cart, user, message, onClose, onQuantity, onSignIn, onCheckout }) {
  const { cents } = cartTotals(cart);

  return <Dialog title="Your bag" onClose={onClose} sheet>
    <Notice>{message}</Notice>
    {cart.items.length === 0 ? <div className="empty cart-empty"><ShoppingBag /><p>Your bag is empty.</p>
      <button className="button secondary" onClick={onClose}>Continue shopping</button></div> : <>
      <ul className="cart-list">{cart.items.map(({ product, quantity }) => <li key={product.id}>
        <ProductImage product={product} className="thumb" />
        <div><strong>{product.name}</strong><p className="muted">{money(product.unitPriceCents)}</p>
          <div className="quantity">
            <button className="icon-button" aria-label={'Decrease ' + product.name} onClick={() => onQuantity(product, quantity - 1)}><Minus size={15} /></button>
            <span>{quantity}</span>
            <button className="icon-button" aria-label={'Increase ' + product.name} disabled={quantity === 1000} onClick={() => onQuantity(product, quantity + 1)}><Plus size={15} /></button>
          </div>
        </div><strong>{money(product.unitPriceCents * quantity)}</strong>
      </li>)}</ul>
      <div className="cart-bottom"><div className="total-row"><span>Estimated subtotal</span><strong>{money(cents)}</strong></div>
        <p className="muted">Stock and current prices are checked when you place the order.</p>
        <button className="button primary wide" onClick={user ? onCheckout : onSignIn}>
          {user ? 'Review checkout' : 'Sign in to order'}
        </button>
      </div>
    </>}
  </Dialog>;
}
