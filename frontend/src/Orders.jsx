import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { Bell, Check, CircleDollarSign, PackageCheck, RotateCw, ShoppingBag } from 'lucide-react';
import { api, pathWithQuery } from './api.js';
import { date, money, reference } from './model.js';
import { Notice, PageControls, Status } from './ui.jsx';
import { useRemote } from './useRemote.js';

export function Orders({ token }) {
  const [page, setPage] = useState(0);
  const orders = useRemote(pathWithQuery('/api/orders', { page, size: 10 }), token, 5000);
  return <section className="container page-space narrow">
    <div className="section-heading"><div><h1>Your orders</h1><p>Follow the progress of each purchase.</p></div>
      <button className="icon-button" aria-label="Refresh orders" onClick={orders.reload}><RotateCw size={17} /></button></div>
    <Notice error={orders.error} />
    {orders.loading && <p role="status">Loading orders…</p>}
    {orders.data && (orders.data.content.length ?
      <><ul className="order-list">{orders.data.content.map(order => <li key={order.id}>
        <Link className="order-card" to={'/orders/' + order.id}>
          <span className="record-icon"><ShoppingBag size={21} /></span>
          <div><strong>{reference(order.id)}</strong><p className="muted">{date(order.createdAt)}</p></div>
          <Status value={order.status} /><strong>{money(order.totalCents)}</strong>
        </Link></li>)}</ul>
      <PageControls page={page} totalPages={orders.data.totalPages} onChange={setPage} /></> :
      <div className="empty"><ShoppingBag /><h2>No orders yet</h2><Link className="button primary" to="/">Browse the shop</Link></div>)}
  </section>;
}

export function OrderRoute({ token }) {
  const { id } = useParams();
  return <OrderDetail key={id} id={id} token={token} />;
}

function OrderDetail({ token, id }) {
  const { data: order, loading, error, reload } = useRemote('/api/orders/' + id, token, 1500);
  const [payment, setPayment] = useState(null);
  const [busy, setBusy] = useState(false);
  const [paymentError, setPaymentError] = useState(null);

  async function pay(simulation) {
    setPaymentError(null);
    setBusy(true);
    try {
      const attempt = await api('/api/payments', { method: 'POST', token, body: { orderId: id, simulation } });
      setPayment(attempt);
      reload();
    } catch (failure) {
      setPaymentError(failure);
    } finally {
      setBusy(false);
    }
  }

  return <section className="container page-space narrow">
    <Link className="back-link" to="/orders">All orders</Link>
    <Notice error={error} />
    {loading && <p role="status">Loading order…</p>}
    {order && <>
      <div className="section-heading">
        <div><h1>Order {reference(id)}</h1><p>{date(order.createdAt)}</p></div><Status value={order.status} />
      </div>
      <div className="order-progress" aria-label="Order progress">
        <div className="done"><Check /> Order placed</div>
        <div className={order.status === 'AWAITING_PAYMENT' || order.status === 'CONFIRMED' || order.reason === 'PAYMENT_DECLINED' ? 'done' : ''}><PackageCheck /> Stock reserved</div>
        <div className={order.status === 'CONFIRMED' ? 'done' : ''}><CircleDollarSign /> Payment approved</div>
      </div>
      <div className="surface">
        <h2>Items in this order</h2>
        <ul className="order-lines">{order.items.map(item => <li key={item.productId}>
          <div><strong>{item.name}</strong><p className="muted">{money(item.unitPriceCents)} × {item.quantity}</p></div>
          <strong>{money(item.unitPriceCents * item.quantity)}</strong>
        </li>)}</ul>
        <div className="total-row"><strong>Total</strong><strong>{money(order.totalCents)}</strong></div>
      </div>
      {order.status === 'PENDING_INVENTORY' && <Notice success>Checking stock. This page updates automatically.</Notice>}
      {order.status === 'AWAITING_PAYMENT' && <div className="surface payment">
        <h2>Demo payment</h2><p>Choose an outcome to complete the order. No money is charged.</p>
        {payment ? <Notice success>Payment recorded. Updating your order…</Notice> : <div className="button-row">
          <button className="button primary" disabled={busy} onClick={() => pay('APPROVE')}>Approve payment</button>
          <button className="button secondary" disabled={busy} onClick={() => pay('DECLINE')}>Decline payment</button>
        </div>}
        <Notice error={paymentError} />
      </div>}
      {order.status === 'CONFIRMED' && <Notice success>Your order is confirmed. A message is available in your inbox.</Notice>}
      {order.status === 'CANCELLED' && <Notice>{order.reason === 'INSUFFICIENT_STOCK'
        ? 'There was insufficient stock to fill this order.' : 'Your payment was declined and reserved stock was released.'}</Notice>}
    </>}
  </section>;
}

export function Inbox({ token }) {
  const [page, setPage] = useState(0);
  const [busy, setBusy] = useState(null);
  const [error, setError] = useState(null);
  const inbox = useRemote(pathWithQuery('/api/notifications', { page, size: 10 }), token, 8000);

  async function markRead(id) {
    setBusy(id);
    setError(null);
    try {
      await api('/api/notifications/' + id + '/read', { method: 'PATCH', token });
      inbox.reload();
    } catch (failure) {
      setError(failure);
    } finally {
      setBusy(null);
    }
  }

  return <section className="container page-space narrow">
    <div className="section-heading"><div><h1>Your inbox</h1><p>Confirmation and cancellation messages for your orders.</p></div>
      <button className="icon-button" aria-label="Refresh inbox" onClick={inbox.reload}><RotateCw size={17} /></button></div>
    <Notice error={error ?? inbox.error} />
    {inbox.loading && <p role="status">Loading messages…</p>}
    {inbox.data && (inbox.data.content.length ? <>
      <ul className="order-list">{inbox.data.content.map(message => <li
        className={'message-card' + (message.readAt ? '' : ' unread')} key={message.id}>
        <span className="record-icon"><Bell size={19} /></span>
        <div><strong>{message.message}</strong><p className="muted">{date(message.createdAt)}</p>
          <Link className="back-link" to={'/orders/' + message.orderId}>View order {reference(message.orderId)}</Link></div>
        {!message.readAt && <button className="button secondary" disabled={busy !== null} onClick={() => markRead(message.id)}>Mark as read</button>}
      </li>)}</ul>
      <PageControls page={page} totalPages={inbox.data.totalPages} onChange={setPage} />
    </> : <div className="empty"><Bell /><h2>You're all caught up</h2><p>Order updates will appear here.</p></div>)}
  </section>;
}
