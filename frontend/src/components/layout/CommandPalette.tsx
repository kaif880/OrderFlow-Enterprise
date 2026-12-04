import { useEffect, useState } from 'react';
import { ArrowUpRight, Search } from 'lucide-react';
import { useNavigate } from 'react-router-dom';
import { findCommands } from '../../config/commands';
import { fetchOrders } from '../../services/orderApi';
import type { OrderSummaryRow } from '../../types/order';
import { Modal } from '../ui/Modal';

export function CommandPalette({ open, onClose, roles }: { open: boolean; onClose: () => void; roles: string[] }) {
  const navigate = useNavigate();
  const [query, setQuery] = useState('');
  const [orders, setOrders] = useState<OrderSummaryRow[]>([]);
  const [orderError, setOrderError] = useState(false);
  const [searchingOrders, setSearchingOrders] = useState(false);
  const term = query.trim();
  const commands = findCommands(query, roles);
  const orderSearchAllowed = findCommands('orders', roles).some(({ path }) => path === '/orders');
  const searchOrders = orderSearchAllowed && /^ORD-[\w-]{3,}$/i.test(term);

  useEffect(() => {
    if (!open || !searchOrders) return;
    const controller = new AbortController();
    const timer = window.setTimeout(() => {
      setSearchingOrders(true);
      void fetchOrders({ search: term, page: 0, size: 5 }, controller.signal).then(({ data }) => {
        if (!controller.signal.aborted) setOrders((data?.content ?? []).filter((order) => order.orderNumber.toLowerCase().includes(term.toLowerCase())));
      }).catch(() => {
        if (!controller.signal.aborted) setOrderError(true);
      }).finally(() => {
        if (!controller.signal.aborted) setSearchingOrders(false);
      });
    }, 250);
    return () => { window.clearTimeout(timer); controller.abort(); };
  }, [open, term, searchOrders]);

  function close() {
    setQuery('');
    setOrders([]);
    setOrderError(false);
    setSearchingOrders(false);
    onClose();
  }

  function go(path: string) {
    close();
    navigate(path);
  }

  return (
    <Modal open={open} title="Search OrderFlow" onClose={close}>
      <form className="command-search" onSubmit={(event) => {
        event.preventDefault();
        if (commands[0]) go(commands[0].path);
        else if (orders[0]) go(`/orders/${orders[0].id}`);
      }}>
        <Search size={18} aria-hidden="true" />
        <input data-initial-focus aria-label="Search pages or order number" placeholder="Find a page or enter ORD-…"
          value={query} onChange={(event) => {
            setQuery(event.target.value);
            setOrders([]);
            setOrderError(false);
            setSearchingOrders(false);
          }} />
      </form>
      <ul className="command-results">
        {commands.map((command) => (
          <li key={command.path}><button type="button" onClick={() => go(command.path)}>{command.label}<ArrowUpRight size={14} aria-hidden="true" /></button></li>
        ))}
        {searchOrders && orders.map((order) => (
          <li key={order.id}><button type="button" onClick={() => go(`/orders/${order.id}`)}>{order.orderNumber}<span>{order.status.replaceAll('_', ' ').toLowerCase()}</span></button></li>
        ))}
      </ul>
      {commands.length === 0 && orders.length === 0 && <p role="status" className="quiet-message">
        {searchingOrders ? 'Searching orders…' : orderError ? 'Order search is unavailable.' : 'No matching pages or orders.'}
      </p>}
    </Modal>
  );
}
