import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { fetchNotifications, markNotificationRead } from '../../services/eventMonitorApi';
import type { NotificationItem } from '../../types/events';
import { Modal } from '../ui/Modal';

export function NotificationCenter({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [rows, setRows] = useState<NotificationItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [refresh, setRefresh] = useState(0);
  const [saving, setSaving] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    const controller = new AbortController();
    setLoading(true);
    setError('');
    void fetchNotifications({ page: 0, size: 8 }, controller.signal).then(({ content }) => {
      if (!controller.signal.aborted) setRows(content);
    }).catch(() => {
      if (!controller.signal.aborted) setError('Notifications are unavailable.');
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [open, refresh]);

  async function markRead(id: string) {
    setSaving(id);
    setError('');
    try {
      const saved = await markNotificationRead(id);
      setRows((current) => current.map((item) => item.id === id ? saved : item));
    } catch {
      setError('Could not mark the notification as read.');
    } finally {
      setSaving(null);
    }
  }

  return (
    <Modal open={open} title="Notifications" onClose={onClose}>
      {loading && <p className="quiet-message" role="status">Loading recent notifications…</p>}
      {error && <p className="quiet-message" role="alert">{error} <button type="button" className="text-link" onClick={() => setRefresh((value) => value + 1)}>Retry</button></p>}
      {!loading && !error && rows.length === 0 && <p className="quiet-message">You have no notifications yet.</p>}
      {!loading && <ul className="notifications-list">
        {rows.map((item) => (
          <li key={item.id}>
            <div>
              <p className="font-semibold">{item.subject}</p>
              <p className="muted mt-1 text-xs">{item.orderNumber} · {new Date(item.createdAt).toLocaleString()}</p>
            </div>
            {!item.readAt && <button type="button" className="text-link shrink-0" disabled={saving !== null}
              onClick={() => void markRead(item.id)}>Mark read</button>}
          </li>
        ))}
      </ul>}
      <div className="border-t border-slate-200 px-5 py-3"><Link to="/events/notifications" onClick={onClose} className="text-link">View notification history</Link></div>
    </Modal>
  );
}
