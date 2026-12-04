import { Moon, Sun } from 'lucide-react';
import { useSyncExternalStore } from 'react';
import { changeTheme, getResolvedTheme, getTheme, subscribeTheme } from '../../context/themeStore';

export function ThemeControl({ compact = false }: { compact?: boolean }) {
  const preference = useSyncExternalStore(subscribeTheme, getTheme);
  const theme = useSyncExternalStore(subscribeTheme, getResolvedTheme);
  if (compact) {
    const dark = theme === 'dark';
    const label = dark ? 'Switch to light theme' : 'Switch to dark theme';
    return (
      <button className="shell-icon" type="button" title={label} aria-label={label}
        onClick={() => changeTheme(dark ? 'light' : 'dark')}>
        {dark ? <Sun size={18} aria-hidden="true" /> : <Moon size={18} aria-hidden="true" />}
      </button>
    );
  }
  return (
    <label className="grid gap-1.5 text-sm font-medium">
      Color theme
      <select className="surface-input" value={preference} onChange={(event) => changeTheme(event.target.value)}>
        <option value="system">Use device setting</option>
        <option value="light">Light</option>
        <option value="dark">Dark</option>
      </select>
    </label>
  );
}
