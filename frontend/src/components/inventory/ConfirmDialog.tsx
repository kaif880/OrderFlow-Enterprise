import { Modal } from '../ui/Modal';

interface ConfirmDialogProps {
  open: boolean;
  title: string;
  description: string;
  confirmLabel?: string;
  tone?: 'primary' | 'danger';
  busy?: boolean;
  onCancel: () => void;
  onConfirm: () => void;
}

export function ConfirmDialog({ open, title, description, confirmLabel = 'Confirm',
  tone = 'primary', busy = false, onCancel, onConfirm }: ConfirmDialogProps) {
  return (
    <Modal open={open} title={title} onClose={onCancel} dismissible={!busy}>
      <div className="grid gap-5 p-5">
        <p className="muted text-sm">{description}</p>
        <div className="flex flex-wrap justify-end gap-2">
          <button type="button" data-initial-focus disabled={busy} onClick={onCancel} className="secondary-button">Cancel</button>
          <button type="button" disabled={busy} onClick={onConfirm}
            className={tone === 'danger' ? 'danger-button' : 'primary-button'}>{busy ? 'Processing…' : confirmLabel}</button>
        </div>
      </div>
    </Modal>
  );
}
