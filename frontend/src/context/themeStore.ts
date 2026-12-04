import { parseTheme, resolveTheme, THEME_KEY, type ThemePreference } from '../config/theme';

const media = window.matchMedia('(prefers-color-scheme: dark)');
const listeners = new Set<() => void>();
let preference: ThemePreference = 'system';
let snapshot: ThemePreference = preference;

function applyTheme() {
  const theme = resolveTheme(preference, media.matches);
  document.documentElement.dataset.theme = theme;
  snapshot = preference;
  for (const listener of listeners) listener();
}

function loadTheme() {
  try {
    preference = parseTheme(window.localStorage.getItem(THEME_KEY));
  } catch {
    preference = 'system';
  }
  applyTheme();
}

loadTheme();
media.addEventListener('change', applyTheme);
window.addEventListener('storage', (event) => {
  if (event.key === THEME_KEY || event.key === null) loadTheme();
});

export const getTheme = () => snapshot;
export const getResolvedTheme = () => resolveTheme(snapshot, media.matches);
export function subscribeTheme(listener: () => void) {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

export function changeTheme(value: string) {
  preference = parseTheme(value);
  try {
    window.localStorage.setItem(THEME_KEY, preference);
  } catch {
    // The preference still applies in this tab when storage is unavailable.
  }
  applyTheme();
}
