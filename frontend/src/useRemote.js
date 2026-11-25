import { useCallback, useEffect, useState } from 'react';
import { api } from './api.js';

export function useRemote(path, token, refreshMs = 0) {
  const [result, setResult] = useState(null);
  const [revision, setRevision] = useState(0);
  const reload = useCallback(() => setRevision(value => value + 1), []);
  const current = result?.path === path && result.token === token ? result : null;

  useEffect(() => {
    if (!path) return;
    const request = new AbortController();
    let inFlight = false;
    async function load() {
      if (inFlight) return;
      inFlight = true;
      try {
        const data = await api(path, { token, signal: request.signal });
        if (!request.signal.aborted) setResult({ path, token, data });
      } catch (error) {
        if (!request.signal.aborted) setResult({ path, token, error });
      } finally {
        inFlight = false;
      }
    }
    load();
    const timer = refreshMs && setInterval(load, refreshMs);
    return () => {
      request.abort();
      if (timer) clearInterval(timer);
    };
  }, [path, token, refreshMs, revision]);

  return { ...current, loading: Boolean(path && !current), reload };
}
