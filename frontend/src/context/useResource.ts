import { useEffect, useState } from 'react';

export interface Resource<T> {
  data: T | null;
  loading: boolean;
  error: string | null;
}

export function useResource<T>(load: (signal: AbortSignal) => Promise<T | null>, refresh: number): Resource<T> {
  const [state, setState] = useState<(Resource<T> & { load: typeof load; refresh: number }) | null>(null);
  useEffect(() => {
    const controller = new AbortController();
    void load(controller.signal).then((data) => {
      if (!controller.signal.aborted) setState({ load, refresh, data, loading: false, error: data === null ? 'No response data received.' : null });
    }).catch((error: unknown) => {
      if (!controller.signal.aborted) setState({ load, refresh, data: null, loading: false, error: error instanceof Error ? error.message : 'Unable to load data.' });
    });
    return () => controller.abort();
  }, [load, refresh]);
  if (state?.load === load && state.refresh === refresh) return state;
  return { data: null, loading: true, error: null };
}
